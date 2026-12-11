package ktsidle.app

import ktsidle.app.editor.IndentStyle
import ktsidle.app.editor.ScriptEditor
import ktsidle.app.editor.Search
import ktsidle.app.editor.Words
import ktsidle.app.repl.ReplInput
import ktsidle.app.ui.TextSize
import ktsidle.core.KtsSession
import ktsidle.core.Log
import ktsidle.core.SessionState
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Desktop
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBoxMenuItem
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JToolBar
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent

/** What the user decided when asked about a tab with unsaved edits. */
internal enum class CloseChoice { SAVE, DISCARD, CANCEL }

/** What to do when the file changed on disk while this tab held edits (ticket 10). */
internal enum class OverwriteChoice { OVERWRITE, DISCARD, SAVE_AS }

/** What to do when an idle tab's file changed on disk. */
internal enum class ExternalChangeChoice { RELOAD, KEEP }

/** What to do when an idle tab's file no longer exists (ticket 34). */
internal enum class DeletedChoice { CLOSE, SAVE_AS, KEEP }

/**
 * Main window content: tabbed editor on the left, console on the right, status bar at the
 * bottom (ADR-0015, ADR-0025). All execution goes through [KtsSession].
 *
 * Several documents share one window and one execution process. The process is not per tab
 * (ADR-0023/0024): switching tabs runs nothing, and a run whose document differs from the
 * process's context rebuilds it — that is the core's decision, not the panel's.
 */
class KtsIdlePanel(
    private val session: KtsSession,
    executor: Executor = defaultRunExecutor(),
    private val runArguments: RunArguments = RunArguments(),
    private val standardInput: StandardInput = StandardInput(),
    private val recentFiles: RecentFiles = RecentFiles(),
    /**
     * Shared by every text surface in this window (ADR-0043). The default is an in-memory
     * instance so tests and `--acceptance` never write the real registry; `IdleFrame` passes
     * the stored one.
     */
    private val textSize: TextSize = TextSize(),
    /**
     * Window-level editor appearance (ticket 04): remembered across restarts, applied to every
     * tab including the ones opened later. In-memory by default so tests never touch the user's
     * registry; `IdleFrame` passes the stored one.
     */
    private val editorPreferences: EditorPreferences = EditorPreferences(MemorySettings()),
    /** Where Find in Files starts next time (ticket 01); per-user, like the run arguments. */
    private val searchPreferences: SearchPreferences = SearchPreferences(),
    /**
     * Where Open and Save As start (ticket v4-06). In-memory by default so tests never write
     * the user's registry; `IdleFrame` passes the stored one.
     */
    private val dialogDirectories: DialogDirectories = DialogDirectories()
) : JPanel(BorderLayout()) {

    private val console = ConsoleView(textSize)
    private val controller = SessionController(
        session,
        console,
        executor,
        onRunningChanged = { running -> runOnEdt { setRunning(running) } },
        onStateChanged = { state -> runOnEdt { showState(state) } },
        onWaitingForInput = { waiting -> runOnEdt { waitingForInput(waiting) } }
    )
    private val replInput = ReplInput(textSize).apply {
        onSubmit = { submitRepl(it) }
        onEndInput = { endScriptInput() }
    }
    private val findBar = FindBar().apply { isVisible = false }
    private val menuShortcut = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx

    /** Matches of the current query in the current tab, and which one the caret sits on. */
    private var findMatches: List<IntRange> = emptyList()
    private var findIndex = -1

    /** The pattern behind the current matches, so a replacement can expand `\1` against it. */
    private var findCompiled: Search.Compiled? = null

    /** Why the current query produced nothing, when it is the pattern's fault rather than the file's. */
    private var findError: String? = null
    private var findText = ""

    private val documents = mutableListOf<EditorTab>()
    /** The tab strip component of each document, so a title change has one place to land. */
    private val tabHeaders = mutableMapOf<EditorTab, TabHeader>()

    /** Typing aids per document (tickets v6-02/03); one controller per text surface. */
    private val completionByTab = mutableMapOf<EditorTab, CompletionController>()
    private val callTipByTab = mutableMapOf<EditorTab, CallTipController>()

    /**
     * The REPL's aids, created on first use. `by lazy` keeps construction order irrelevant:
     * the pair closes over `controller`, which is initialized before any keystroke can ask.
     */
    private val replCompletion by lazy { completionFor(replInput.textComponent()) }
    private val replCallTip by lazy { callTipFor(replInput.textComponent()) }
    private var replAidsReady = false
    private val tabs = JTabbedPane().apply {
        // Ctrl+Tab is the tab switch; leaving it to focus traversal would make the same
        // keystroke do something different depending on which component has focus.
        focusTraversalKeysEnabled = false
    }

    private val statusLabel = JLabel("就绪").apply {
        font = font.deriveFont(Font.PLAIN, 12f)
        foreground = Color(0x6B6B6B)
        border = BorderFactory.createEmptyBorder(4, 10, 4, 10)
    }

    /**
     * Who the live session belongs to, kept on screen at all times (ADR-0032). The console
     * is one session for the whole window: after switching tabs the REPL still holds the
     * previous document's variables, and until this label existed the only clue was a notice
     * printed at the moment of the switch — which is exactly when the user was not looking.
     */
    private val sessionLabel = JLabel(SESSION_NONE).apply {
        font = font.deriveFont(Font.PLAIN, 12f)
        foreground = Color(0x6B6B6B)
        border = BorderFactory.createEmptyBorder(4, 0, 4, 10)
    }

    /** Startup is the one wait with no output to watch; a moving bar says "still working". */
    private val busyBar = JProgressBar().apply {
        isIndeterminate = true
        isVisible = false
        isBorderPainted = false
        preferredSize = Dimension(72, 8)
        maximumSize = Dimension(72, 8)
    }
    /**
     * Cursor position (ticket 11). A separate label from [statusLabel] because the two say
     * unrelated things: one is "what the session is doing", the other is "where you are in
     * the document". Overloading the same label meant a run's status erased the position.
     */
    private val positionLabel = JLabel("Ln 1, Col 1").apply {
        font = font.deriveFont(Font.PLAIN, 12f)
        foreground = Color(0x6B6B6B)
        border = BorderFactory.createEmptyBorder(4, 10, 4, 10)
    }
    private val statusBar = JPanel(BorderLayout()).apply {
        background = Color(0xF7F7F7)
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, Color(0xE0E0E0))
        preferredSize = Dimension(0, 26)
        add(statusLabel, BorderLayout.WEST)
        add(sessionLabel, BorderLayout.CENTER)
        add(
            JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
                isOpaque = false
                add(busyBar)
                add(positionLabel)
            },
            BorderLayout.EAST
        )
    }

    private var replHadFocus = false

    /** Which document the live session was last bound to, and the arguments it last used. */
    private var sessionOwner: EditorTab? = null
    private var sessionOwnerName: String? = null
    private var sessionArgs: List<String> = emptyList()

    /** Notified whenever the window title would change. */
    var onTitleChanged: (String) -> Unit = {}

    val runAction: Action = action("运行脚本", KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0)) { runCurrentScript() }
    /**
     * Ticket 08. `Ctrl+F5` rather than the ticket's `Shift+F5`: that binding is Stop and has
     * been since ticket 02, and moving a shipped accelerator would break the one shortcut a
     * user reaches for while a script is stuck.
     */
    val runWithArgumentsAction: Action = action(
        "带参数运行…",
        KeyStroke.getKeyStroke(KeyEvent.VK_F5, menuShortcut)
    ) { runWithArguments() }
    /**
     * Ticket 13. `Ctrl+F9` is the compile-only binding every JetBrains IDE puts there, which
     * is where a Kotlin user's hand already goes when they want "does this even build".
     */
    val checkAction: Action = action(
        "检查（只编译）",
        KeyStroke.getKeyStroke(KeyEvent.VK_F9, menuShortcut)
    ) { checkCurrentScript() }
    val stopAction: Action = action(
        "停止并重置会话",
        KeyStroke.getKeyStroke(KeyEvent.VK_F5, KeyEvent.SHIFT_DOWN_MASK)
    ) { stopRun() }.apply { isEnabled = false }
    val restartAction: Action = action(
        "重启会话",
        KeyStroke.getKeyStroke(KeyEvent.VK_F5, KeyEvent.SHIFT_DOWN_MASK or menuShortcut)
    ) { restartSession() }
    val resetAction: Action = action("重置会话", KeyStroke.getKeyStroke(KeyEvent.VK_R, menuShortcut)) { resetSession() }
    val sendToReplAction: Action = action(
        "发送到 REPL",
        KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, menuShortcut)
    ) { sendSelectionToRepl() }
    val clearOutputAction: Action = action("清空控制台", null) { controller.clearOutput() }
    val zoomInAction: Action = action("放大字号", KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, menuShortcut)) {
        zoomBy(1)
    }
    val zoomOutAction: Action = action("缩小字号", KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, menuShortcut)) {
        zoomBy(-1)
    }
    val resetZoomAction: Action = action("重置字号", KeyStroke.getKeyStroke(KeyEvent.VK_0, menuShortcut)) {
        resetFontSize()
    }
    val newTabAction: Action = action("新建标签", KeyStroke.getKeyStroke(KeyEvent.VK_T, menuShortcut)) { newScript() }
    val closeTabAction: Action = action("关闭标签", KeyStroke.getKeyStroke(KeyEvent.VK_W, menuShortcut)) { closeCurrentTab() }
    val saveCopyAction: Action = action(
        "保存副本…",
        KeyStroke.getKeyStroke(KeyEvent.VK_S, menuShortcut or KeyEvent.ALT_DOWN_MASK)
    ) { saveCopyAs() }
    val openAction: Action = action("打开…", KeyStroke.getKeyStroke(KeyEvent.VK_O, menuShortcut)) {
        ScriptDialogs.chooseScriptToOpen(this@KtsIdlePanel, dialogDirectories)?.let(::loadScript)
    }
    val saveAction: Action = action("保存", KeyStroke.getKeyStroke(KeyEvent.VK_S, menuShortcut)) { saveScript() }
    val saveAsAction: Action = action(
        "另存为…",
        KeyStroke.getKeyStroke(KeyEvent.VK_S, menuShortcut or KeyEvent.SHIFT_DOWN_MASK)
    ) { saveDocumentAs(currentTab()) }
    val quitAction: Action = action("退出", KeyStroke.getKeyStroke(KeyEvent.VK_Q, menuShortcut)) {
        requestCloseThroughWindow()
    }

    private val recentMenu = JMenu("最近打开")

    /**
     * Built on first use rather than during construction. [buildMenuBar] reads the action
     * properties, and a property initializer runs before the ones declared below it — which
     * is how `编辑` and `格式` once ended up with blank items: `JMenuItem(null)` draws an
     * empty row instead of failing. Declaring the bar after every action would work until
     * somebody adds an action near the top; `by lazy` makes the order impossible to get wrong.
     */
    val menuBar: JMenuBar by lazy { buildMenuBar() }

    init {
        tabs.addChangeListener {
            refreshTabTitles()
            notifyTitle()
            // Each tab has its own caret, so the position shown must be the new tab's.
            refreshCaret()
            // Switching to a tab is the moment the user could notice someone else's edit.
            tabOf(tabs.selectedComponent)?.let(::checkExternalChange)
            // The matches belonged to the tab that was open; search the new one.
            if (findBar.isVisible) refreshMatches()
            // A popup anchored to the old caret belongs to the old tab (ticket v6-03).
            closeTypingAids()
        }

        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, editorArea(), console).apply {
            resizeWeight = 0.62
            dividerSize = 6
            border = BorderFactory.createEmptyBorder()
        }

        console.attachInput(replInput)
        // Clicking an earlier `>>>` line loads it back for editing; it never runs on its own.
        console.onInputLineClicked = { line ->
            replInput.setInput(line)
            replInput.focusInput()
        }
        // Clicking a `file:line` frame reveals that line in whichever tab owns the file.
        console.onJumpRequested = ::revealInEditor
        console.onSaveRequested = ::saveConsoleAs

        addTab()
        installWindowShortcuts()
        add(split, BorderLayout.CENTER)
        add(statusBar, BorderLayout.SOUTH)
        refreshRecentMenu()
        wireFindBar()
        replInput.onCompleteRequested = { replCompletion.forceOpen() }
        replInput.onCallTipRequested = { replCallTip.forceOpen() }
        replAidsReady = true
        minimumSize = Dimension(640, 420)
        showState(session.state)
        notifyTitle()
    }

    // ---- tabs ---------------------------------------------------------------

    private fun addTab(): EditorTab {
        val tab = EditorTab(
            ScriptEditor(textSize).apply {
                setLineNumbersVisible(editorPreferences.lineNumbers)
                setCodeContextVisible(editorPreferences.codeContext)
                setIndentWidth(editorPreferences.indentWidth)
            }
        )
        tab.editor.onModified = { tabEdited(tab) }
        // Both callbacks read the *current* tab at fire time rather than capturing this one:
        // a background document still emits caret events after the user switched away, and
        // the status bar must describe what is on screen, not what emits the event.
        tab.editor.onCaretMoved = { line, column -> if (tab === currentTab()) showCaret(line, column) }
        tab.editor.onGoToLine = { goToLine() }
        documents += tab
        tabs.addTab(tab.tabTitle(), tab.editor)
        val index = tabs.indexOfComponent(tab.editor)
        // The title is no longer painted by the tabbed pane itself: it comes from this
        // component, which also carries the × (ADR-0031). Both are refreshed together.
        tabHeaders[tab] = TabHeader(tab.tabTitle()).apply {
            toolTipText = tab.tooltip()
            onClose = { closeTab(tab) }
            onSelect = {
                select(tab)
                tab.editor.focus()
            }
            tabs.setTabComponentAt(index, this)
        }
        tabs.setToolTipTextAt(index, tab.tooltip())
        attachTypingAids(tab)
        return tab
    }

    /**
     * Two typing aids per text surface: completion and call tip (tickets v6-02/03). Each
     * tab has its own text component, so each tab gets its own controllers, but both use the
     * same class — the lesson ADR-0047 records from find: two implementations, two feels.
     */
    private fun attachTypingAids(tab: EditorTab) {
        val completion = completionFor(tab.editor.textComponent())
        val callTip = callTipFor(tab.editor.textComponent())
        completionByTab[tab] = completion
        callTipByTab[tab] = callTip
        tab.editor.onCompleteRequested = { completion.forceOpen() }
        tab.editor.onCallTipRequested = { callTip.forceOpen() }
    }

    private fun completionFor(field: JTextComponent) = CompletionController(
        field = field,
        canRequest = { controller.sessionState == SessionState.Ready && !controller.isBusy },
        request = { qualifier, answer ->
            controller.complete(qualifier) { names -> runOnEdt { answer(names) } }
        },
        onOpen = ::closeCallTips
    )

    private fun callTipFor(field: JTextComponent) = CallTipController(
        field = field,
        canRequest = { controller.sessionState == SessionState.Ready && !controller.isBusy },
        request = { callee, answer ->
            controller.callTip(callee) { tip -> runOnEdt { answer(tip) } }
        },
        onOpen = ::closeCompletions
    )

    /** Which surface the Edit menu acts on: wherever the keyboard was last (ADR-0047). */
    private fun activeCompletion(): CompletionController? =
        if (replAidsReady && focusIsInRepl()) replCompletion else completionByTab[currentTab()]

    private fun activeCallTip(): CallTipController? =
        if (replAidsReady && focusIsInRepl()) replCallTip else callTipByTab[currentTab()]

    private fun focusIsInRepl(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        return owner != null && SwingUtilities.isDescendingFrom(owner, replInput)
    }

    private fun closeCompletions() {
        completionByTab.values.forEach { it.close() }
        if (replAidsReady) replCompletion.close()
    }

    private fun closeCallTips() {
        callTipByTab.values.forEach { it.close() }
        if (replAidsReady) replCallTip.close()
    }

    /** A run, a tab switch or a stop: every timer and popup goes away. */
    private fun closeTypingAids() {
        closeCompletions()
        closeCallTips()
    }

    internal fun tabCount(): Int = documents.size

    internal fun tabTitles(): List<String> = documents.map { it.tabTitle() }

    /** Test seam: the strip component of a tab, or null when the index is out of range. */
    internal fun tabHeader(index: Int): TabHeader? =
        if (index in 0 until tabs.tabCount) tabs.getTabComponentAt(index) as? TabHeader else null

    internal fun selectedTabIndex(): Int = tabs.selectedIndex

    internal fun currentTab(): EditorTab = tabOf(tabs.selectedComponent) ?: documents.first()

    private fun tabOf(component: java.awt.Component?): EditorTab? =
        documents.firstOrNull { it.editor === component }

    internal fun selectTab(index: Int) {
        if (index !in documents.indices) return
        tabs.selectedComponent = documents[index].editor
        documents[index].editor.focus()
    }

    private fun select(tab: EditorTab) {
        val index = tabs.indexOfComponent(tab.editor)
        if (index >= 0) tabs.selectedIndex = index
    }

    // ---- status bar position and Help (ticket 11) ---------------------------

    private fun showCaret(line: Int, column: Int) {
        positionLabel.text = "Ln $line, Col $column"
    }

    /** Re-reads the caret of whichever tab is now in front. */
    private fun refreshCaret() {
        val tab = tabOf(tabs.selectedComponent) ?: return
        showCaret(tab.editor.caretLine(), tab.editor.caretColumn())
    }

    /** Test seam: what the status bar currently says about the cursor. */
    internal fun positionText(): String = positionLabel.text

    /**
     * How a browser is opened. Replacing it is how the tests prove both paths: the one where
     * the URI is handed to the desktop, and the one where there is no desktop to hand it to.
     * It throws instead of returning a boolean so a real failure and a stubbed one fail alike.
     */
    internal var openBrowser: (java.net.URI) -> Unit = { uri ->
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            throw UnsupportedOperationException("当前系统没有可用的浏览器")
        }
        Desktop.getDesktop().browse(uri)
    }

    /**
     * S8: Help → Kotlin Docs. Silence is the one outcome that is not allowed here — a menu
     * item that does nothing reads as a broken build, so a failed launch says why and prints
     * the address for the user to copy.
     */
    internal fun openKotlinDocs() {
        try {
            openBrowser(KOTLIN_DOCS)
            statusLabel.text = "已在浏览器打开 Kotlin 文档"
        } catch (failure: Exception) {
            reportNotice("无法打开浏览器，请手动访问 $KOTLIN_DOCS（${failure.message ?: failure::class.simpleName}）")
        }
    }

    /**
     * Help → 快捷键. The rows are read off the menu bar plus the bindings that no longer have
     * a menu (ADR-0031), so the dialog cannot promise a key the app does not bind.
     */
    internal fun shortcutEntries(): List<ShortcutEntry> = menuShortcuts(menuBar) + windowShortcuts()

    internal fun openShortcuts() {
        displayShortcuts(shortcutEntries())
    }

    /**
     * Test seam: a modal dialog would block the event thread the tests run on. Replacing this
     * is how they assert what the dialog would list.
     */
    internal var displayShortcuts: (List<ShortcutEntry>) -> Unit = { entries ->
        showShortcutReference(this, entries)
    }

    /**
     * Help → 使用说明 (ticket 41). Offline by construction: the document is generated here,
     * the only live part is the shortcut table read off the menu bar.
     */
    internal fun openHelp() = displayHelp(HelpText.html(shortcutEntries(), About.version))

    internal var displayHelp: (String) -> Unit = { html -> showHelpWindow(this, html) }

    /** Ticket 03: Shift+F1 looks up the word under the caret (IDLE's context help). */
    val contextHelpAction: Action = action(
        "查阅当前词",
        KeyStroke.getKeyStroke(KeyEvent.VK_F1, KeyEvent.SHIFT_DOWN_MASK)
    ) { contextHelp() }

    /**
     * The selection wins when there is one — the user already said which text they mean — and
     * otherwise the word under the caret. No word is a status line, not a dialog: nothing went
     * wrong, the caret is just sitting somewhere uninteresting.
     */
    fun contextHelp() {
        val tab = currentTab()
        val selection = tab.editor.selectedText().takeIf { it.isNotBlank() && '\n' !in it }
        val word = selection ?: Words.at(tab.editor.text(), tab.editor.caretOffset())
        if (word == null) {
            statusLabel.text = "光标下没有可查的词"
            return
        }
        openInBrowser(ContextHelp.uri(word), "已在浏览器搜索 $word（kotlinlang.org）")
    }

    /**
     * S8's rule applies here too: a menu item that silently does nothing reads as a broken
     * build, so a missing browser prints the address for the user to copy.
     */
    internal fun openInBrowser(uri: java.net.URI, success: String) {
        try {
            openBrowser(uri)
            statusLabel.text = success
        } catch (failure: Exception) {
            // A modal dialog for "I could not open a browser" is worse than the address itself:
            // the address is what the user needs, and the console is where addresses live.
            console.appendNotice(
                "无法打开浏览器，请手动访问 $uri（${failure.message ?: failure::class.simpleName}）"
            )
        }
    }

    /** Help → 关于 (ADR-0036): which version and which Kotlin line this copy is. */
    internal fun openAbout() = displayAbout()

    internal var displayAbout: () -> Unit = {
        JOptionPane.showMessageDialog(this, About.text(), "关于 ${About.NAME}", JOptionPane.INFORMATION_MESSAGE)
    }

    /** Closes [tab], asking first when it holds unsaved edits. Returns false on cancel. */
    internal fun closeTab(tab: EditorTab): Boolean {
        if (tab.isDirty) {
            when (confirmClosePrompt(tab)) {
                CloseChoice.CANCEL -> return false
                CloseChoice.SAVE -> {
                    select(tab)
                    // A cancelled save dialog means "do not close", not "close anyway".
                    if (!saveDocument(tab)) return false
                }
                CloseChoice.DISCARD -> Unit
            }
        }
        val index = tabs.indexOfComponent(tab.editor)
        if (index >= 0) tabs.remove(index)
        completionByTab.remove(tab)?.close()
        callTipByTab.remove(tab)?.close()
        documents.remove(tab)
        tabHeaders.remove(tab)
        // A closed document cannot be what the session answers to; the session itself stays
        // alive, so the label goes back to "no owner" rather than to the next tab's name.
        if (sessionOwner === tab) forgetSession()
        discardScratch(tab)
        // Closing the last tab is not quitting: the window stays usable.
        if (documents.isEmpty()) addTab()
        refreshTabTitles()
        notifyTitle()
        currentTab().editor.focus()
        return true
    }

    fun closeCurrentTab(): Boolean = closeTab(currentTab())

    /**
     * Everything the window asks before it goes away (ticket v4-02).
     *
     * The run comes first, deliberately: a dirty tab can still be cancelled one by one, but
     * a killed script cannot be brought back, and asking about saves first would let the
     * user make half a dozen decisions before being told the real news.
     *
     * The kill itself is not re-implemented here. Closing the window ends the JVM and the
     * shutdown hook closes the session (ADR-0023) — one way to stop a process, not two.
     */
    fun confirmQuit(): Boolean {
        if (controller.isBusy && !quitRunningPrompt(awaitingInput)) return false
        return confirmCloseAll()
    }

    /**
     * Asks about every dirty tab before the window closes, last tab first: a user who
     * cancels halfway should not discover that the earlier tabs were already closed.
     */
    fun confirmCloseAll(): Boolean {
        for (tab in documents.toList().asReversed()) {
            if (!tab.isDirty) continue
            when (confirmClosePrompt(tab)) {
                CloseChoice.CANCEL -> return false
                CloseChoice.DISCARD -> Unit
                CloseChoice.SAVE -> {
                    select(tab)
                    if (!saveDocument(tab)) return false
                }
            }
        }
        // The window is going away and nothing will run from these again, so the scratch file
        // does not outlive the session that needed it (ADR-0033).
        documents.forEach(::discardScratch)
        return true
    }

    private fun tabEdited(tab: EditorTab) {
        syncTabTitle(tab)
        if (tab === currentTab()) notifyTitle()
    }

    /**
     * One place where a title lands: the tabbed pane keeps `getTitleAt` (accessibility, and
     * the tests that read it), the visible text lives in the header next to the ×.
     */
    private fun syncTabTitle(tab: EditorTab) {
        val index = tabs.indexOfComponent(tab.editor)
        if (index < 0) return
        tabs.setTitleAt(index, tab.tabTitle())
        tabs.setToolTipTextAt(index, tab.tooltip())
        tabHeaders[tab]?.apply {
            setTitle(tab.tabTitle())
            toolTipText = tab.tooltip()
        }
    }

    private fun refreshTabTitles() {
        documents.forEach(::syncTabTitle)
    }

    // ---- document state -----------------------------------------------------

    fun scriptText(): String = currentTab().editor.text()

    fun setScriptText(source: String) = currentTab().editor.setText(source)

    /** True while a run, evaluation or reset is still in flight (used by the bundle acceptance). */
    val isBusy: Boolean get() = controller.isBusy

    /** True while the running script is blocked on `readLine()` (ADR-0046 §5). */
    @Volatile
    private var awaitingInput = false

    fun documentTitle(): String {
        val tab = currentTab()
        return ScriptFiles.title(tab.file, tab.isDirty)
    }

    fun consoleText(): String = console.text()

    /**
     * A new tab rather than a cleared one: nothing the user typed is thrown away.
     *
     * At most one untitled document exists at a time (ADR-0033). A second nameless document
     * would have no way to be told apart: both would run from the one scratch path (ADR-0032)
     * and therefore share the session keyed on it (ADR-0024) — one document's REPL variables
     * answering while another is on screen. Naming is the price of a second document, which
     * is the rule IDLE applies at Run (`getfilename`), moved one step earlier because our
     * session identity needs a path before a run rather than at one.
     */
    fun newScript() {
        val untitled = documents.firstOrNull { it.file == null }
        if (untitled != null) {
            select(untitled)
            untitled.editor.focus()
            if (!untitled.isDirty) {
                // The placeholder from startup (or from closing the last tab) is already the
                // blank document the user asked for. Saying so beats doing nothing visible.
                statusLabel.text = "已有一个空白文档"
                return
            }
            // It holds work, so it is a document the user wants to keep; it gets the name it
            // was going to need anyway, and New then starts from an actually blank page.
            if (!saveDocumentAs(untitled)) {
                statusLabel.text = "未命名文档只能有一个：请先为它命名"
                return
            }
        }
        select(addTab())
        notifyTitle()
        currentTab().editor.focus()
    }

    /**
     * Opens [file] in its own tab, or selects the tab that already has it. Reading the same
     * file twice must not produce two buffers that can drift apart.
     */
    fun loadScript(file: File) {
        val open = documents.firstOrNull { it.isBoundTo(file) }
        if (open != null) {
            select(open)
            open.editor.focus()
            return
        }
        val loaded = try {
            ScriptFiles.load(file)
        } catch (notUtf8: ScriptFiles.NotUtf8Exception) {
            // ADR-0038: refuse rather than decode with replacement characters. Opening it
            // read-only would only postpone the moment its contents get overwritten.
            statusLabel.text = "无法打开 ${file.name}：不是 UTF-8"
            reportError("${notUtf8.message}\n\n先用别的工具转成 UTF-8，再打开。")
            return
        } catch (failure: Exception) {
            statusLabel.text = "无法打开 ${file.name}：${failure.message ?: "未知原因"}"
            reportError("无法读取 ${file.name}：${failure.message ?: "未知原因"}")
            return
        }
        val source = loaded.text
        // The one empty untitled tab is a placeholder, not a document: opening a file into it
        // is what the user expects, and it keeps the tab bar from growing a blank page.
        val placeholder = documents.singleOrNull()
            ?.takeIf { it.file == null && !it.isDirty && it.editor.text().isEmpty() }
        val tab = placeholder ?: addTab()
        tab.file = file
        tab.eol = loaded.eol
        tab.savedText = source
        tab.lastKnown = ScriptFiles.stamp(file)
        // ADR-0030: the argument line is part of the document's state, so opening a file
        // brings back the line it was last run with — and nothing from the tab before it.
        tab.runArguments = runArguments.of(file)
        tab.stdin = standardInput.of(file)
        tab.editor.setText(source)
        select(tab)
        refreshTabTitles()
        notifyTitle()
        recentFiles.remember(file)
        refreshRecentMenu()
        // ADR-0024: warm the execution process for this document now, so the first F5 does
        // not also pay the compiler start-up. ADR-0026: only if the session is idle — opening
        // a file must never move the session away from the document that last ran.
        controller.prepare(file.absolutePath)
        // ADR-0038 promised a note when a file mixes CRLF and LF, because the next save
        // rewrites every line: the status bar is where the user can still decide not to.
        statusLabel.text = openedStatus(file, loaded)
        tab.editor.focus()
    }

    /** What the status bar says after an open; mixed line endings are the only surprise. */
    private fun openedStatus(file: File, loaded: LoadedScript): String {
        val convention = loaded.eol.name
        return if (loaded.mixedEol) {
            "已打开 ${file.name} · 混合行尾，保存时会统一为 $convention"
        } else {
            "已打开 ${file.name}"
        }
    }

    /** Saves the current tab, asking for a name when there is none yet. */
    fun saveScript(): Boolean = saveDocument(currentTab())

    fun saveScriptTo(file: File) {
        writeTo(currentTab(), ScriptFiles.withKtsExtension(file))
    }

    private fun saveDocument(tab: EditorTab): Boolean {
        val file = tab.file ?: return saveDocumentAs(tab)
        return writeTo(tab, file)
    }

    private fun saveDocumentAs(tab: EditorTab): Boolean {
        val chosen = chooseSaveTarget(tab.file) ?: return false
        return writeTo(tab, ScriptFiles.withKtsExtension(chosen))
    }

    private fun writeTo(tab: EditorTab, target: File): Boolean {
        if (!confirmOverwrite(tab, target)) return false
        // A new path is a new file's worth of risk: the chooser in save mode does not ask,
        // so a Save As onto yesterday's copy would replace it without a word (ticket v4-01).
        if (!confirmReplace(tab, target, "另存为")) return false
        // Asked before the write binds the tab to `target`: a first save or a Save As moves
        // the document to a new path, and its argument line has to move with it (ADR-0030).
        val rebinding = !tab.isBoundTo(target)
        return try {
            // Strip before writing, not while writing: the document has to change so one
            // Ctrl+Z can put the spaces back (ticket 05).
            if (trimOnSave) tab.editor.trimTrailingWhitespace()
            // ADR-0038: the file ends with a line break. What gets written is decided here,
            // but the buffer only catches up after the write succeeded — a failed save must
            // not leave the document modified.
            val text = tab.editor.text()
            val diskText = if (text.endsWith("\n")) text else text + "\n"
            val outcome = ScriptFiles.writeAtomically(target, diskText, tab.eol)
            if (diskText != text) tab.editor.ensureTrailingNewline()
            tab.file = target
            tab.savedText = tab.editor.text()
            tab.lastKnown = ScriptFiles.stamp(target)
            refreshTabTitles()
            notifyTitle()
            statusLabel.text = if (outcome.atomic) {
                "已保存 ${target.name}"
            } else {
                "已保存 ${target.name}（文件系统不支持原子保存）"
            }
            recentFiles.remember(target)
            refreshRecentMenu()
            // The old path keeps its own line: the file it names may still exist, and it is
            // the one that was actually run last. Only the new binding gets a copy.
            if (rebinding) {
                runArguments.remember(target, tab.runArguments)
                standardInput.remember(target, tab.stdin)
            }
            // A save is not a context switch (ADR-0026): this only reaches for an idle session.
            controller.prepare(target.absolutePath)
            true
        } catch (failure: Exception) {
            // A failed save must be visible: silently keeping the dirty marker is how people
            // lose a morning of work.
            statusLabel.text = "保存失败：${failure.message ?: "未知原因"}"
            reportError("无法保存 ${target.name}：${failure.message ?: "未知原因"}")
            false
        }
    }

    /**
     * Before overwriting, checks whether someone else wrote the file since this tab read it.
     * Only for the tab's own file: saving to a fresh path cannot destroy another version.
     */
    private fun confirmOverwrite(tab: EditorTab, target: File): Boolean {
        if (!tab.isBoundTo(target)) return true
        val known = tab.lastKnown ?: return true
        val now = ScriptFiles.stamp(target)
        if (now == known) return true
        return when (overwritePrompt(tab, now == null)) {
            OverwriteChoice.OVERWRITE -> true
            OverwriteChoice.DISCARD -> false
            OverwriteChoice.SAVE_AS -> {
                // The save happened through the other path; this call must not write again.
                saveDocumentAs(tab)
                false
            }
        }
    }

    /**
     * Before writing to a path that is **not** this tab's file, asks when a file is already
     * there (ticket v4-01).
     *
     * `confirmOverwrite` answers the "someone changed my file" question and only for the
     * bound path; this answers "is this a file at all". The chooser in save mode is no help:
     * Swing's `JFileChooser` returns a `File` without checking, unlike the native dialog.
     *
     * [verb] names the action so the same dialog can serve Save As and Save Copy As without
     * pretending they are the same thing.
     */
    private fun confirmReplace(tab: EditorTab, target: File, verb: String): Boolean {
        if (tab.isBoundTo(target)) return true
        if (!target.exists()) return true
        val shared = documents.any { it !== tab && it.isBoundTo(target) }
        return replacePrompt(target, verb, shared)
    }

    /** `Save Copy As`: writes the text elsewhere and leaves the tab bound to its own file. */
    fun saveCopyAs() {
        val tab = currentTab()
        val chosen = chooseSaveTarget(tab.file) ?: return
        val target = ScriptFiles.withKtsExtension(chosen)
        if (!confirmReplace(tab, target, "副本")) return
        try {
            val outcome = ScriptFiles.writeCopy(target, tab.editor.text(), tab.eol)
            statusLabel.text = if (outcome.atomic) {
                "已复制到 ${target.name}"
            } else {
                "已复制到 ${target.name}（文件系统不支持原子保存）"
            }
            recentFiles.remember(target)
            refreshRecentMenu()
        } catch (failure: Exception) {
            statusLabel.text = "复制失败：${failure.message ?: "未知原因"}"
            reportError("无法写入 ${target.name}：${failure.message ?: "未知原因"}")
        }
    }

    /**
     * Saves everything the console holds — folded middles included — as plain text
     * (ticket v4-04). The text goes out verbatim: it is a transcript, not a script, so
     * neither ADR-0038's trailing line break nor line-ending conversion applies.
     */
    fun saveConsoleAs() {
        val target = chooseConsoleTarget(currentTab().file) ?: return
        if (target.exists() && !replacePrompt(target, "另存控制台", false)) return
        try {
            val outcome = ScriptFiles.writeCopy(target, console.fullText())
            val suffix = if (outcome.atomic) "" else "（文件系统不支持原子保存）"
            statusLabel.text = "控制台已保存 ${target.name}$suffix"
        } catch (failure: Exception) {
            statusLabel.text = "保存失败：${failure.message ?: "未知原因"}"
            reportError("无法写入 ${target.name}：${failure.message ?: "未知原因"}")
        }
    }

    // ---- external changes (ticket 10) ---------------------------------------

    /** Called when the window regains focus: the file may have changed while we were away. */
    fun checkExternalChanges() = checkExternalChange(currentTab())

    private fun checkExternalChange(tab: EditorTab) {
        if (tab !in documents) return
        val file = tab.file ?: return
        val known = tab.lastKnown ?: return
        val now = ScriptFiles.stamp(file)
        if (now == null) {
            // The file is gone (deleted or renamed behind the window). Saying nothing would
            // let the next Ctrl+S silently recreate it (ticket 34).
            when (fileDeletedPrompt(tab)) {
                DeletedChoice.CLOSE -> closeTab(tab)
                DeletedChoice.SAVE_AS -> {
                    select(tab)
                    if (tab in documents) saveDocumentAs(tab)
                }
                // Keeping the buffer means the question is settled: ask again only after the
                // user saves, which is the point where the file gets recreated.
                DeletedChoice.KEEP -> tab.lastKnown = null
            }
            return
        }
        if (now == known) return
        when (externalChangePrompt(tab)) {
            ExternalChangeChoice.RELOAD -> reload(tab)
            // The user's buffer wins. Remember the disk state so the question is asked once.
            ExternalChangeChoice.KEEP -> tab.lastKnown = now
        }
    }

    private fun reload(tab: EditorTab) {
        val file = tab.file ?: return
        // Reloading is destructive on its own terms, so a dirty buffer gets its own question
        // instead of being folded into the three-way prompt above.
        if (tab.isDirty && !confirmDiscardPrompt(tab)) return
        val loaded = try {
            ScriptFiles.load(file)
        } catch (failure: Exception) {
            reportError("无法重新加载 ${file.name}：${failure.message ?: "未知原因"}")
            return
        }
        val source = loaded.text
        tab.eol = loaded.eol
        tab.editor.setText(source)
        tab.savedText = source
        tab.lastKnown = ScriptFiles.stamp(file)
        refreshTabTitles()
        notifyTitle()
        statusLabel.text = "已重新加载 ${file.name}" + if (loaded.mixedEol) {
            " · 混合行尾，保存时会统一为 ${loaded.eol.name}"
        } else {
            ""
        }
    }

    // ---- recent files -------------------------------------------------------

    private fun refreshRecentMenu() {
        recentMenu.removeAll()
        // Ticket 40: a script deleted outside the window must not keep a place in the menu;
        // pruning happens here rather than in the store so `list()` stays a pure read.
        val files = recentFiles.prune()
        if (files.isEmpty()) {
            recentMenu.add(JMenuItem("（暂无）").apply { isEnabled = false })
            return
        }
        files.forEachIndexed { index, file ->
            // "1 C:\work\a\main.kts": the position, then the path. Two scripts called main.kts
            // in different folders are otherwise two identical rows (ticket v5-10).
            recentMenu.add(JMenuItem(action("${recentPosition(index)} ${file.absolutePath}", null) { openRecent(file) }).apply {
                toolTipText = file.absolutePath
            })
        }
    }

    /** IDLE's `ulchars` position for entry [index]: `1`-`9`, then `0`, then `A`-`K`. */
    private fun recentPosition(index: Int): Char = RECENT_POSITIONS[index.coerceIn(0, RECENT_POSITIONS.lastIndex)]

    private fun openRecent(file: File) {
        if (!file.isFile) {
            reportNotice("文件已不存在：${file.path}")
            recentFiles.forget(file)
            refreshRecentMenu()
            return
        }
        loadScript(file)
    }

    /** Test seam: the entries the Recent Files menu currently shows. */
    internal fun recentItems(): List<JMenuItem> =
        (0 until recentMenu.menuComponentCount).mapNotNull { recentMenu.getMenuComponent(it) as? JMenuItem }

    /**
     * Runs the current tab and paints the diagnostics back onto it: the console says what
     * failed, the editor says where (ticket 04). The tab is captured before the run so a
     * result cannot land in a different document the user switched to meanwhile.
     */
    /**
     * Runs the current document. [stdin] overrides the document's recorded input for this one
     * run; F5 passes null and gets the document's own (ADR-0037). Input never moves the
     * session: only a context change does (ADR-0024).
     */
    fun runCurrentScript(args: List<String> = emptyList(), stdin: String? = null) {
        val tab = currentTab()
        val target = documentForRun() ?: return
        rememberSession(tab, target, args)
        controller.runScript(tab.editor.text(), target.absolutePath, args, tab.displayName, stdin ?: tab.stdin) { result ->
            runOnEdt { tab.editor.showDiagnostics(result.errors) }
        }
    }

    /**
     * The session outlives tabs, so the panel — not the tab — is what remembers who the
     * session currently answers to. Called at submission time, before the core has had a
     * chance to switch contexts, so the label never claims a session that does not exist yet.
     */
    private fun rememberSession(tab: EditorTab, target: File, args: List<String>) {
        tab.runPath = target
        sessionOwner = tab
        sessionOwnerName = if (tab.file == null) "${Scratch.FILE_NAME}（未命名）" else tab.displayName
        sessionArgs = args
        refreshSessionLabels()
    }

    /** The session died — reset, stop, restart — so it answers to nobody until the next run. */
    private fun forgetSession() {
        sessionOwner = null
        sessionOwnerName = null
        sessionArgs = emptyList()
        refreshSessionLabels()
    }

    private fun refreshSessionLabels() {
        val owner = sessionOwnerName
        val detail = RunBlocks.arguments(sessionArgs).let { if (it.isEmpty()) "" else " args=$it" }
        sessionLabel.text = if (owner == null) SESSION_NONE else "会话：$owner$detail"
        sessionLabel.toolTipText = if (owner == null) {
            "尚无会话；下一次运行会建立会话"
        } else {
            "REPL 与控制台属于这个会话；切换文档不会重置它，改变运行文件的路径才会"
        }
        documents.forEach { tab -> tabHeaders[tab]?.setSessionOwner(tab === sessionOwner) }
    }

    /**
     * Runs the current document with arguments (ticket 08, ADR-0030). Order matters: the
     * document is saved first, so cancelling the save cancels the whole action instead of
     * opening an argument dialog for a run that could not happen.
     *
     * The dialog starts from this document's own line — never the previous tab's — and
     * cancelling leaves both the tab and the store untouched: "not this time" is not an
     * edit to the document.
     */
    fun runWithArguments() {
        documentForRun() ?: return
        // Read the tab after the save: Save As is what gave an untitled document its path,
        // and the line has to land under the path the run will actually use.
        val tab = currentTab()
        val inputs = argumentsPrompt(tab.runArguments, tab.stdin) ?: return
        tab.runArguments = inputs.arguments
        tab.stdin = inputs.stdin
        runArguments.remember(tab.file, inputs.arguments)
        standardInput.remember(tab.file, inputs.stdin)
        runCurrentScript(Arguments.parse(inputs.arguments), inputs.stdin)
    }

    /**
     * Compiles the current document and paints the diagnostics on it (ticket 13).
     *
     * Same save-first rule as Run — a diagnostic has to point into the file the user is
     * looking at, and cancelling the save cancels the action — but nothing else is shared
     * with it: no context, no session reset, no variables lost. That is the promise the
     * whole feature rests on, so this deliberately does not call [runCurrentScript].
     */
    fun checkCurrentScript() {
        val tab = currentTab()
        val target = documentForRun("检查") ?: return
        controller.check(tab.editor.text(), target.absolutePath, tab.displayName) { errors ->
            runOnEdt { tab.editor.showDiagnostics(errors) }
        }
    }

    /**
     * Every run and check needs a real path: `__FILE__` must point at it (ADR-0024), and a
     * dirty document has to reach disk first or the script would read stale contents.
     *
     * An untitled document no longer stops to ask for a name (ADR-0032). It is written to
     * the scratch file and run from there; the tab stays untitled, so Save As still decides
     * what the document becomes. If the scratch file cannot be written the old Save As rule
     * comes back, with a notice saying why.
     */
    private fun documentForRun(actionLabel: String = "运行"): File? {
        val tab = currentTab()
        if (tab.file == null) return documentForUntitled(tab, actionLabel)
        return if (tab.isDirty && !saveDocument(tab)) null else tab.file
    }

    /**
     * Untitled: scratch file first, and Ask-for-a-name only if the scratch write failed. A
     * successful scratch run does not count as a save — the tab stays dirty and untitled.
     */
    private fun documentForUntitled(tab: EditorTab, actionLabel: String): File? =
        runScratch(tab) ?: if (saveDocumentAs(tab)) {
            tab.file
        } else {
            statusLabel.text = "请先保存后再$actionLabel"
            null
        }

    /**
     * Writes the untitled document to the scratch path. Returns null — leaving the caller to
     * fall back to Save As — when the disk refuses, because running from a path that is not
     * there would report `__FILE__` pointing at nothing.
     */
    private fun runScratch(tab: EditorTab): File? = try {
        val target = scratchProvider(tab.editor.text())
        tab.scratchPath = target
        if (!scratchNoticeShown) {
            scratchNoticeShown = true
            console.appendNotice("— 未命名文档通过临时文件运行：${target.path} —\n")
        }
        target
    } catch (failure: Exception) {
        reportNotice("无法写入临时文件（${failure.message ?: failure::class.simpleName}），将要求先保存")
        null
    }

    /** Test seam for the scratch write; the default is the user's `~/.kts-idle/temp.kts`. */
    internal var scratchProvider: (String) -> File = { source ->
        Scratch.write(source, File(System.getProperty("user.home")))
    }

    /**
     * Deletes the scratch file [tab] borrowed, now that nothing on screen needs it (ADR-0033).
     *
     * One fixed path is what keeps an untitled document's session warm (ADR-0032), and it is
     * the only thing a run leaves on disk. Deleting it while a run is in flight would pull the
     * source out from under a compiler still reading it, so a busy panel leaves the file alone
     * — the next run overwrites that same path anyway.
     */
    private fun discardScratch(tab: EditorTab) {
        if (isBusy) return
        tab.scratchPath?.let(Scratch::discard)
    }

    /** The scratch path is worth explaining once, not on every F5. */
    private var scratchNoticeShown = false

    /** Test seam: what the status bar says about the live session. */
    internal fun sessionText(): String = sessionLabel.text

    /** Test seam: whether the startup indicator is moving. */
    internal fun busyIndicatorVisible(): Boolean = busyBar.isVisible

    /** Test seams for the typing aids: the window, not the popup, is what a headless test sees. */
    internal fun completionVisible(): Boolean = completionByTab[currentTab()]?.isOpen == true

    internal fun completionShown(): List<String> = completionByTab[currentTab()]?.shown ?: emptyList()

    internal fun callTipVisible(): Boolean = callTipByTab[currentTab()]?.isShowing == true

    internal fun callTipShown(): String? = callTipByTab[currentTab()]?.shown

    internal fun replCompletionVisible(): Boolean = replAidsReady && replCompletion.isOpen

    internal fun replCallTipVisible(): Boolean = replAidsReady && replCallTip.isShowing

    // ---- test seams for modal dialogs ---------------------------------------

    /** Returns the raw argument line and standard input, or null when the user cancels. */
    internal var argumentsPrompt: (String, String) -> ScriptDialogs.RunInputs? = { args, stdin ->
        ScriptDialogs.askRunInputs(this, args, stdin)
    }

    /** Which choice the user made about an unsaved tab. */
    internal var confirmClosePrompt: (EditorTab) -> CloseChoice = { tab -> askCloseChoice(tab) }

    /** Where "save as" points; null when the user cancels. */
    internal var chooseSaveTarget: (File?) -> File? = { current ->
        ScriptDialogs.chooseScriptToSave(this, current, dialogDirectories)
    }

    /** The file vanished from disk while the tab held it (ticket 34). */
    internal var fileDeletedPrompt: (EditorTab) -> DeletedChoice = { tab ->
        val choice = JOptionPane.showOptionDialog(
            this,
            "「${tab.displayName}」在磁盘上已不存在（可能被删除或改名）。",
            "文件已不存在",
            JOptionPane.YES_NO_CANCEL_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            arrayOf("关闭标签", "另存为", "保留内容"),
            "保留内容"
        )
        when (choice) {
            0 -> DeletedChoice.CLOSE
            1 -> DeletedChoice.SAVE_AS
            else -> DeletedChoice.KEEP
        }
    }

    /** The file changed on disk while the tab was open. */
    internal var externalChangePrompt: (EditorTab) -> ExternalChangeChoice = { tab ->
        val reload = JOptionPane.showOptionDialog(
            this,
            "「${tab.displayName}」已在外部修改。要重新加载磁盘上的内容吗？",
            "文件已在外部修改",
            JOptionPane.YES_NO_OPTION,
            JOptionPane.QUESTION_MESSAGE,
            null,
            arrayOf("重新加载", "保留当前内容"),
            "重新加载"
        )
        if (reload == 0) ExternalChangeChoice.RELOAD else ExternalChangeChoice.KEEP
    }

    /** The tab is dirty and reloading would throw those edits away. */
    internal var confirmDiscardPrompt: (EditorTab) -> Boolean = { tab ->
        JOptionPane.showConfirmDialog(
            this,
            "「${tab.displayName}」有未保存的修改，重新加载会丢弃它们。继续吗？",
            "KTS IDLE",
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.YES_OPTION
    }

    /** The file changed on disk and is about to be overwritten by this save. */
    internal var overwritePrompt: (EditorTab, Boolean) -> OverwriteChoice = { tab, deleted ->
        val message = if (deleted) {
            "「${tab.displayName}」在磁盘上已不存在，是否另存为？"
        } else {
            "「${tab.displayName}」已在外部修改，保存会覆盖它。"
        }
        val options = if (deleted) arrayOf("另存为", "放弃") else arrayOf("覆盖", "放弃", "另存为")
        val choice = JOptionPane.showOptionDialog(
            this,
            message,
            "文件已在外部修改",
            JOptionPane.YES_NO_CANCEL_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            options,
            options[0]
        )
        when {
            deleted -> if (choice == 0) OverwriteChoice.SAVE_AS else OverwriteChoice.DISCARD
            choice == 0 -> OverwriteChoice.OVERWRITE
            choice == 1 -> OverwriteChoice.DISCARD
            else -> OverwriteChoice.SAVE_AS
        }
    }

    /**
     * The target already exists and is not this tab's file: writing would replace it
     * (ticket v4-01). [shared] means another open tab is bound to the same path — worth one
     * sentence of warning, not worth blocking on.
     */
    internal var replacePrompt: (File, String, Boolean) -> Boolean = { target, verb, shared ->
        val message = buildString {
            append("${verb}会替换「${target.name}」，磁盘上的内容将丢失。")
            if (shared) append("\n\n它也开在另一个标签里，那个标签里的内容不会跟着变。")
        }
        JOptionPane.showOptionDialog(
            this,
            message,
            "文件已存在",
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            arrayOf("覆盖", "取消"),
            "取消"
        ) == 0
    }

    /**
     * The window is about to close while a run is still in flight (ticket v4-02). [waiting]
     * means the script is blocked on `readLine()` rather than merely running: same outcome,
     * different sentence, because a user who is being asked to answer would rather know that
     * stopping means the answer never arrives.
     */
    internal var quitRunningPrompt: (Boolean) -> Boolean = { waiting ->
        val message = if (waiting) {
            "脚本正在等输入。退出会终止它：脚本里的变量，以及还没送进去的那行输入，都会丢弃。"
        } else {
            "脚本还在运行。退出会终止它，脚本里的变量会丢弃——和「停止」的结果一样。"
        }
        JOptionPane.showOptionDialog(
            this,
            message,
            "脚本还在运行",
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE,
            null,
            arrayOf("退出并终止", "取消"),
            "取消"
        ) == 0
    }

    /** Where the console's own text goes; null when the user cancels (ticket v4-04). */
    internal var chooseConsoleTarget: (File?) -> File? = { current ->
        ScriptDialogs.chooseConsoleSave(this, current, dialogDirectories)
    }

    /** Failure and notice dialogs, so a headless test never opens a window. */
    internal var reportError: (String) -> Unit = { message ->
        JOptionPane.showMessageDialog(this, message, "KTS IDLE", JOptionPane.ERROR_MESSAGE)
    }

    internal var reportNotice: (String) -> Unit = { message ->
        JOptionPane.showMessageDialog(this, message, "KTS IDLE", JOptionPane.INFORMATION_MESSAGE)
    }

    private fun askCloseChoice(tab: EditorTab): CloseChoice {
        val choice = JOptionPane.showOptionDialog(
            this,
            "「${tab.displayName}」有未保存的修改，是否保存？",
            "KTS IDLE",
            JOptionPane.YES_NO_CANCEL_OPTION,
            JOptionPane.QUESTION_MESSAGE,
            null,
            arrayOf("保存", "不保存", "取消"),
            "保存"
        )
        return when (choice) {
            0 -> CloseChoice.SAVE
            1 -> CloseChoice.DISCARD
            else -> CloseChoice.CANCEL
        }
    }

    /** Kills the execution process; the variables go with it (ADR-0023). */
    fun stopRun() {
        forgetSession()
        controller.stop()
    }

    fun restartSession() {
        forgetSession()
        controller.restart()
    }

    fun statusText(): String = statusLabel.text

    /**
     * Says something in the status bar without touching a document — the second launch's
     * handed-over request can fail to find its file, and that is not a document event
     * (ADR-0034).
     */
    fun say(message: String) {
        statusLabel.text = message
    }

    fun sessionState(): SessionState = session.state

    /**
     * Sends a REPL fragment to the same session the editor runs in; echoes it first (ADR-0019).
     * Returns false — without eating the text — when the core is still busy.
     *
     * The fragment is echoed before it is sent, and the input is only cleared once the core
     * says it was complete: an unfinished `fun f() =` turns the prompt into `...` and keeps
     * the text so the next line can continue it (ticket 03).
     */
    fun submitRepl(line: String): Boolean {
        // While a script waits for input, Enter answers it — one Enter must not feed both
        // the script and the shell (ADR-0046 §5).
        if (awaitingInput) {
            console.appendInput(replInput.echoPrompt() + line + "\n")
            controller.sendInput(line)
            return true
        }
        if (controller.isBusy) return false
        if (line.isBlank()) return false
        console.appendInput(replInput.echoPrompt() + replInput.echoText(line) + "\n")
        controller.evaluate(line) { result ->
            runOnEdt { replInput.settle(line, incomplete = result.incomplete) }
        }
        return true
    }

    /**
     * A script is blocked on `readLine()` (ADR-0046 §5): say so where the user is already
     * looking, and give the answer a place to go. The status line is set here rather than in
     * [showState] because the session state stays `Busy` throughout — nothing about the
     * process changed, only what it is waiting for.
     */
    internal fun waitingForInput(waiting: Boolean) {
        awaitingInput = waiting
        replInput.setWaiting(waiting)
        if (waiting) {
            statusLabel.text = "脚本正在等待输入…（回车送一行，Esc 结束输入）"
            replInput.focusInput()
        } else {
            statusLabel.text = if (controller.isBusy) "运行中…" else "就绪"
        }
    }

    /** Esc: the script's stream ends here, `readLine()` answers null from now on. */
    private fun endScriptInput() {
        if (!awaitingInput) return
        console.appendNotice("— 已结束脚本的输入（EOF）—\n")
        controller.endInput()
    }

    /** Test seam: whether the window is offering the line to a script rather than the shell. */
    internal fun isAwaitingInput(): Boolean = awaitingInput

    /** Test seams: the shell input and the console, so UI wiring can be asserted. */
    internal fun replInputArea(): ReplInput = replInput

    /** Test seam: the console pane, so folding can be driven the way a reader drives it. */
    internal fun consolePane(): ConsoleView = console

    internal fun consoleView(): ConsoleView = console

    internal fun editorView(): ScriptEditor = currentTab().editor

    /**
     * Reveals a console frame in the tab that owns the file (ticket 09). A file that is no
     * longer open is not an error: the console line stays clickable and does nothing.
     *
     * A bare file name matches by name (ticket v4-04): diagnostics carry absolute paths, but
     * text the user selected — `demo.kts:12` — carries whatever the script chose to print.
     */
    private fun revealInEditor(target: JumpTarget) {
        val path = target.path
        if (path == null) {
            currentTab().editor.reveal(target.line, target.column)
            return
        }
        // A scratch run has a path but no file bound to its tab (ADR-0032): its diagnostics
        // must still land in the document that produced them.
        val bare = File(path).parent == null
        val owner = documents.firstOrNull {
            it.isBoundTo(path) || it.ranFrom(path) || (bare && it.file?.name == path)
        } ?: return
        select(owner)
        owner.editor.reveal(target.line, target.column)
    }

    /** Sends the editor's selection (or the caret's line) to the same session. */
    fun sendSelectionToRepl() {
        submitRepl(currentTab().editor.selectedOrLineText())
    }

    fun resetSession() {
        forgetSession()
        controller.reset()
    }

    fun focusEditor() = currentTab().editor.focus()

    // ---- layout -------------------------------------------------------------

    private fun editorArea(): JPanel = JPanel(BorderLayout()).apply {
        add(
            JToolBar().apply {
                isFloatable = false
                border = BorderFactory.createEmptyBorder(2, 4, 2, 4)
                add(JButton(runAction).apply { isFocusable = false })
                add(JButton(checkAction).apply { isFocusable = false })
                add(JButton(stopAction).apply { isFocusable = false })
                add(JButton(sendToReplAction).apply { isFocusable = false })
                add(JButton(resetAction).apply { isFocusable = false })
            },
            BorderLayout.NORTH
        )
        add(
            JPanel(BorderLayout()).apply {
                add(findBar, BorderLayout.NORTH)
                add(tabs, BorderLayout.CENTER)
            },
            BorderLayout.CENTER
        )
    }

    // ---- find, replace, go to line (ticket 05) --------------------------------

    private fun wireFindBar() {
        findBar.onQueryChanged = { refreshMatches() }
        findBar.onNext = { findNext(forward = true) }
        findBar.onPrevious = { findNext(forward = false) }
        findBar.onSelectAll = { selectAllMatches() }
        findBar.onReplace = { replaceCurrentMatch() }
        findBar.onReplaceAll = { replaceAllMatches() }
        findBar.onClose = { hideFind() }
    }

    val findAction: Action = action("查找…", KeyStroke.getKeyStroke(KeyEvent.VK_F, menuShortcut)) {
        showFind(replacing = false)
    }

    /**
     * S4: Edit → 展开词. It reuses words the buffer already holds, so it is not the
     * "completion" ADR-0007 ruled out (ADR-0040).
     */
    val expandWordAction: Action = action(
        "展开词",
        KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, InputEvent.ALT_DOWN_MASK)
    ) { currentTab().editor.expandWord() }
    val replaceAction: Action = action("替换…", KeyStroke.getKeyStroke(KeyEvent.VK_H, menuShortcut)) {
        showFind(replacing = true)
    }
    val findNextAction: Action = action("查找下一个", KeyStroke.getKeyStroke(KeyEvent.VK_F3, 0)) {
        findNext(forward = true)
    }
    val findPreviousAction: Action = action(
        "查找上一个",
        KeyStroke.getKeyStroke(KeyEvent.VK_F3, KeyEvent.SHIFT_DOWN_MASK)
    ) { findNext(forward = false) }

    /**
     * `Ctrl+F3` (ticket 39): search for what is selected, with no trip through the clipboard.
     *
     * Focus stays in the editor — the user asked to look at the text, not to edit the query,
     * so this deliberately does not go through [showFind] (which puts the caret in the box).
     */
    val findSelectionAction: Action = action(
        "查找选中文本",
        KeyStroke.getKeyStroke(KeyEvent.VK_F3, menuShortcut)
    ) { findSelection() }
    val goToLineAction: Action = action("转到行…", KeyStroke.getKeyStroke(KeyEvent.VK_G, menuShortcut)) {
        goToLine()
    }
    /**
     * Ticket 01: `Alt+F3` is IDLE's binding for Find in Files, and it collides with nothing —
     * `F3` is Find Next and `Ctrl+F3` is "find the selection".
     */
    val findInFilesAction: Action = action(
        "查找在文件里…",
        KeyStroke.getKeyStroke(KeyEvent.VK_F3, InputEvent.ALT_DOWN_MASK)
    ) { openFindInFiles() }
    val commentAction: Action = action("注释/取消注释", KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, menuShortcut)) {
        currentTab().editor.toggleComment()
    }
    val indentAction: Action = action("缩进选区", null) { currentTab().editor.indentSelection() }
    val outdentAction: Action = action("反缩进选区", null) { currentTab().editor.outdentSelection() }

    /**
     * Tickets v6-02/03. Both live in the Edit menu because that is where IDLE puts them, and
     * the menu is the shortcut registry (ADR-0031): the same action is bound on the editor
     * and on the REPL input, so the key works wherever the caret is.
     */
    val completionAction: Action = action("显示补全", KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, menuShortcut)) {
        activeCompletion()?.forceOpen()
    }
    val callTipAction: Action = action(
        "显示调用提示",
        KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SLASH, menuShortcut)
    ) { activeCallTip()?.forceOpen() }

    /**
     * Trailing whitespace is stripped on save by default; the menu and the settings dialog can
     * turn it off. The value lives in [editorPreferences], so both doors — and the next
     * restart — read the one that was written last.
     */
    internal var trimOnSave: Boolean
        get() = editorPreferences.trimOnSave
        set(value) {
            editorPreferences.trimOnSave = value
            trimOnSaveItem?.isSelected = value
        }

    /** The live checkbox, once the menu bar exists; kept in step with [trimOnSave]. */
    private var trimOnSaveItem: JCheckBoxMenuItem? = null

    /**
     * Where the bar looks: whichever text the keyboard was in when it was asked for
     * (ticket v5-04).
     *
     * Decided once, before the bar takes the keyboard, and then remembered while the bar stays
     * open — typing into the query field moves focus out of the text, and re-deciding on every
     * keystroke would flip the search back to the editor behind the console. `F3` and the
     * buttons re-decide from focus, but only when the keyboard is not in the bar.
     */
    private var findInConsole = false

    /** Seam: headless tests cannot take keyboard focus, so they say where the keyboard is. */
    internal var consoleHasFocus: () -> Boolean = { preferredFocusInConsole() }

    private fun preferredFocusInConsole(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return false
        // The REPL input line lives inside the console panel, so "descendant of the console"
        // would answer yes while the user is typing a command — and F3 would search the output
        // above the line they are looking at.
        return console.find.holdsKeyboard(owner)
    }

    private fun focusInFindBar(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return false
        return SwingUtilities.isDescendingFrom(owner, findBar)
    }

    /** Built fresh every time, so switching tabs cannot leave the bar on a stale editor. */
    private fun surface(): FindSurface =
        if (findInConsole) ConsoleFindSurface(console) else EditorFindSurface(currentTab().editor)

    /** `F3` and the bar's buttons follow the keyboard, unless the keyboard is in the bar. */
    private fun refreshSourceFromFocus() {
        if (focusInFindBar()) return
        findInConsole = consoleHasFocus()
    }

    fun showFind(replacing: Boolean) {
        // Reopening the bar while the caret is already in it (Ctrl+F, again) must not flip the
        // search back to the editor behind a console the user was reading.
        if (!focusInFindBar()) findInConsole = consoleHasFocus()
        findBar.isVisible = true
        val mayReplace = replacing && surface().canReplace
        findBar.showReplacing(mayReplace)
        // A dialog here would be louder than the news: the bar simply does not grow a row.
        if (replacing && !mayReplace) statusLabel.text = CONSOLE_READ_ONLY_REPLACE
        findBar.focusQuery()
        refreshMatches()
    }

    fun hideFind() {
        findBar.isVisible = false
        findMatches = emptyList()
        findIndex = -1
        surface().highlight(emptyList())
        surface().focus()
    }

    /**
     * Uses the selection as the query and jumps to the next match (ticket 39).
     *
     * A multi-line selection is refused rather than squeezed into the single-line field: the
     * newline would either be dropped or quoted, and either way the user would be searching
     * for something they did not select.
     */
    fun findSelection() {
        refreshSourceFromFocus()
        val selected = surface().selection()
        if (selected.isBlank()) {
            reportNotice("先选中要查找的文本")
            return
        }
        if ('\n' in selected) {
            reportNotice("选中的内容跨多行，查找框只接受单行")
            return
        }
        findBar.setQuery(selected)
        findBar.isVisible = true
        findBar.showReplacing(findBar.isReplacing() && surface().canReplace)
        refreshMatches()
        findNext(forward = true)
    }

    internal fun findBarView(): FindBar = findBar

    /**
     * Opens the search window, seeded from the document in front: its directory, the selection
     * or the word under the caret, and whatever directory/pattern the last search used.
     *
     * A remembered directory wins over the document's own: the user who searched `/work/lib`
     * yesterday means that directory again, not the folder of whatever tab happens to be open.
     */
    fun openFindInFiles() {
        val tab = currentTab()
        val directory = searchPreferences.directory
            ?: tab.file?.absoluteFile?.parentFile
            ?: File(System.getProperty("user.home"))
        val selection = tab.editor.selectedText().takeIf { it.isNotBlank() && '\n' !in it }
        val query = selection ?: Words.at(tab.editor.text(), tab.editor.caretOffset()) ?: ""
        val options = findBar.options()
        displayFindInFiles(
            FindInFilesWindow.FindInFilesRequest(
                directory,
                searchPreferences.glob,
                query,
                caseSensitive = options.caseSensitive,
                wholeWord = options.wholeWord,
                regex = options.regex
            )
        )
    }

    /** Test seam: a modeless dialog would still need a display; tests assert what it was given. */
    internal var displayFindInFiles: (FindInFilesWindow.FindInFilesRequest) -> Unit = { request ->
        FindInFilesWindow(
            SwingUtilities.getWindowAncestor(this),
            request,
            searchPreferences,
            ::openHit
        ).isVisible = true
    }

    /**
     * A hit lands in the tab that already holds the file, or opens one. Opening can fail the
     * same ways a manual open fails (not UTF-8, gone), and the status bar has already said so.
     */
    internal fun openHit(hit: FileHit) {
        val already = documents.firstOrNull { it.isBoundTo(hit.file) }
        if (already == null) loadScript(hit.file)
        val tab = documents.firstOrNull { it.isBoundTo(hit.file) } ?: return
        select(tab)
        tab.editor.reveal(hit.line, hit.column)
    }

    /** Recomputes matches from the surface in front; the bar shows `current/total`. */
    private fun refreshMatches() {
        val surface = surface()
        findText = findBar.query()
        val result = if (findText.isEmpty()) {
            Search.Result()
        } else {
            surface.find(findText, findBar.options())
        }
        findMatches = result.ranges
        findCompiled = result.compiled
        findError = result.error
        findIndex = -1
        surface.highlight(findMatches)
        // Leaving tints behind on the text the user is no longer searching would read as
        // "these are still hits".
        if (findInConsole) currentTab().editor.showMatches(emptyList()) else console.find.show(emptyList())
        updateFindCounter()
    }

    /** Ranges go stale as soon as the text changes, so F3 re-runs the search when needed. */
    private fun ensureMatches() {
        if (findMatches.isEmpty() || findText != findBar.query() || surface().text() != findSourceText) {
            refreshMatches()
            findSourceText = surface().text()
        }
    }

    private var findSourceText = ""

    private fun updateFindCounter() {
        findBar.setCounter(
            when {
                findError != null -> findError!!
                findBar.query().isEmpty() -> ""
                findMatches.isEmpty() -> "0/0"
                else -> "${(findIndex + 1).coerceAtLeast(0)}/${findMatches.size}"
            }
        )
    }

    private fun findNext(forward: Boolean) {
        refreshSourceFromFocus()
        if (!findBar.isVisible) showFind(replacing = false)
        ensureMatches()
        if (findMatches.isEmpty()) return
        val wrap = findBar.options().wrap
        val next = if (findIndex !in findMatches.indices) {
            val caret = surface().caret()
            if (forward) Search.indexAfter(findMatches, caret, wrap) else Search.indexBefore(findMatches, caret, wrap)
        } else {
            Search.nextIndex(findMatches, findIndex, forward, wrap)
        }
        if (next < 0) {
            // Nothing moved, so the counter still says where the caret is. Saying it out loud is
            // the whole point of the switch: silence here reads as "the file has no other match".
            statusLabel.text = if (forward) "已到文件尾，未环绕" else "已到文件开头，未环绕"
            return
        }
        findIndex = next
        surface().select(findMatches[findIndex])
        updateFindCounter()
    }

    private fun selectAllMatches() {
        refreshSourceFromFocus()
        ensureMatches()
        surface().highlight(findMatches)
        statusLabel.text = if (findMatches.isEmpty()) "没有匹配" else "共 ${findMatches.size} 处匹配"
        updateFindCounter()
    }

    private fun replaceCurrentMatch() {
        if (!surface().canReplace) {
            statusLabel.text = CONSOLE_READ_ONLY_REPLACE
            return
        }
        ensureMatches()
        if (findIndex !in findMatches.indices) {
            findNext(forward = true)
            return
        }
        val range = findMatches[findIndex]
        val replacement = Search.expandAt(
            currentTab().editor.text(),
            findCompiled,
            range,
            findBar.replacement()
        )
        currentTab().editor.replace(range, replacement)
        refreshMatches()
        findNext(forward = true)
    }

    private fun replaceAllMatches() {
        if (!surface().canReplace) {
            statusLabel.text = CONSOLE_READ_ONLY_REPLACE
            return
        }
        ensureMatches()
        if (findMatches.isEmpty()) {
            statusLabel.text = if (findError != null) findError!! else "没有匹配"
            return
        }
        val text = currentTab().editor.text()
        val template = findBar.replacement()
        val edits = findMatches.map { it to Search.expandAt(text, findCompiled, it, template) }
        val count = currentTab().editor.replaceAll(edits)
        statusLabel.text = "已替换 $count 处"
        refreshMatches()
    }

    /** `Ctrl+G` accepts `42` or `42:5`; a line that does not exist is reported, not clamped. */
    fun goToLine() {
        // Decision v5-04: the console has no line numbers to go to, and folding makes "line N"
        // ambiguous there; jumping the editor behind it would answer a question nobody asked.
        if (consoleHasFocus()) {
            statusLabel.text = "控制台没有行号，转到行只在编辑器里可用"
            return
        }
        val input = linePrompt("") ?: return
        val (lineText, columnText) = input.trim().split(":", limit = 2).let { it[0] to it.getOrNull(1) }
        val line = lineText.trim().toIntOrNull()
        val column = columnText?.trim()?.toIntOrNull()
        if (line == null || (columnText != null && column == null)) {
            reportNotice("请输入行号，或「行:列」")
            return
        }
        val editor = currentTab().editor
        if (!editor.goToLine(line, column)) {
            reportNotice("没有第 $line 行（共 ${editor.lineCount()} 行）")
        }
    }

    internal var linePrompt: (String) -> String? = { initial ->
        JOptionPane.showInputDialog(this, "行号（或 行:列）", initial)
    }

    // ---- font size (ADR-0043) ----------------------------------------------

    /**
     * One step of zoom, from the wheel or the Format menu. The size lives in [textSize] and
     * every text surface listens to it, so this needs no per-tab loop: a tab that is created
     * after this call is built at the new size.
     */
    fun zoomBy(delta: Int) = showTextSize(textSize.adjust(delta))

    fun resetFontSize() = showTextSize(textSize.reset())

    /**
     * The wheel has no other feedback, and the menu item closes without a dialog: without
     * this line a user cannot tell "one point bigger" from "already at the limit".
     */
    private fun showTextSize(size: Int) {
        statusLabel.text = "字号 $size pt"
    }

    /** Test seam: what the console is actually drawn at. */
    internal fun consoleFontSize(): Int = console.fontSize()

    // ---- view options (ticket 04) -------------------------------------------

    /** The live checkbox, once the menu bar exists; kept in step with [setLineNumbers]. */
    private var lineNumbersItem: JCheckBoxMenuItem? = null

    /**
     * The one door for the line-number column. It writes the preference first and then applies
     * it to every tab — background tabs included, because this is a window preference, not a
     * property of the document that happens to be in front.
     */
    fun setLineNumbers(visible: Boolean) {
        editorPreferences.lineNumbers = visible
        documents.forEach { it.editor.setLineNumbersVisible(visible) }
        lineNumbersItem?.isSelected = visible
        statusLabel.text = if (visible) "已显示行号" else "已隐藏行号"
    }

    /** Test seam: the column state of the tab in front. */
    internal fun lineNumbersVisible(): Boolean = currentTab().editor.lineNumbersVisible()

    /**
     * Ticket 02: the block-context strip. Same door as the line numbers: write the preference,
     * then apply to every tab, because it is a window preference.
     */
    fun setCodeContext(visible: Boolean) {
        editorPreferences.codeContext = visible
        documents.forEach { it.editor.setCodeContextVisible(visible) }
        codeContextItem?.isSelected = visible
        statusLabel.text = if (visible) "已显示代码上下文" else "已隐藏代码上下文"
    }

    internal fun codeContextVisible(): Boolean = currentTab().editor.codeContextVisible()

    private var codeContextItem: JCheckBoxMenuItem? = null

    private fun codeContextItem(): JCheckBoxMenuItem =
        JCheckBoxMenuItem("显示代码上下文", editorPreferences.codeContext).apply {
            addActionListener { setCodeContext(isSelected) }
            codeContextItem = this
        }

    private fun lineNumbersItem(): JCheckBoxMenuItem =
        JCheckBoxMenuItem("显示行号", editorPreferences.lineNumbers).apply {
            addActionListener { setLineNumbers(isSelected) }
            lineNumbersItem = this
        }

    /**
     * Ticket 05: full height, same width, same x — IDLE's Alt+2.
     *
     * The rectangle to come back to is held in memory only: this is a view state of the current
     * session, and a restart should give the window the size the window manager hands out, not
     * the one from two days ago.
     */
    val zoomHeightAction: Action = action(
        "窗口高度最大化",
        KeyStroke.getKeyStroke(KeyEvent.VK_2, InputEvent.ALT_DOWN_MASK)
    ) { toggleZoomHeight() }

    private var restoreBounds: java.awt.Rectangle? = null
    private var zoomHeightItem: JCheckBoxMenuItem? = null

    /**
     * Toggles between full usable height and the remembered rectangle. A window that is already
     * full height but has nothing remembered (maximized by the user, or a fresh screen) is left
     * alone: "zoom" must never invent a smaller size out of nowhere.
     */
    fun toggleZoomHeight() {
        val window = SwingUtilities.getWindowAncestor(this) ?: return
        val usable = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val bounds = window.bounds
        if (ZoomHeight.isFullHeight(bounds, usable)) {
            val back = restoreBounds ?: return
            window.bounds = back
            restoreBounds = null
        } else {
            restoreBounds = bounds
            window.bounds = ZoomHeight.zoomed(bounds, usable)
        }
        zoomHeightItem?.isSelected = ZoomHeight.isFullHeight(window.bounds, usable)
    }

    private fun zoomHeightItem(): JCheckBoxMenuItem =
        JCheckBoxMenuItem(zoomHeightAction).apply {
            zoomHeightItem = this
            val window = SwingUtilities.getWindowAncestor(this@KtsIdlePanel)
            isSelected = window != null && ZoomHeight.isFullHeight(
                window.bounds,
                java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            )
        }

    // ---- settings dialog (ticket 06) ----------------------------------------

    /** What the dialog opens with: the four values as they are right now. */
    internal fun editorSettings(): EditorSettings = EditorSettings(
        fontSize = textSize.size,
        indentWidth = editorPreferences.indentWidth,
        lineNumbers = editorPreferences.lineNumbers,
        trimOnSave = editorPreferences.trimOnSave
    )

    /**
     * Where the answer comes from. The dialog is not constructed here for the same reason the
     * Find in Files window is not: a test and `--acceptance` have no display, and what has to
     * stay testable is what the panel does with an answer — including the answer "nothing",
     * which is what a cancel is.
     */
    internal var editSettings: (EditorSettings) -> EditorSettings? = { current ->
        SettingsDialog.show(SwingUtilities.getWindowAncestor(this), current)
    }

    val settingsAction: Action = action(
        "设置…",
        KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, menuShortcut)
    ) { openSettings() }

    fun openSettings() {
        val answer = editSettings(editorSettings()) ?: return
        applySettings(answer)
    }

    /**
     * Writes all four through the doors that already exist, so the menu checkboxes and the
     * keyboard shortcuts show the change at once. One store, no second truth (ticket 06).
     */
    fun applySettings(settings: EditorSettings) {
        textSize.set(settings.fontSize)
        setIndentWidth(settings.indentWidth)
        setLineNumbers(settings.lineNumbers)
        trimOnSave = settings.trimOnSave
        // Last, so the four calls above cannot race for the same label and leave whichever
        // ran last on screen as if it were the only thing that changed.
        statusLabel.text = "设置已保存"
    }

    /**
     * The one door for the indent width (ADR-0045). A window preference like the line numbers:
     * every tab changes, background ones included, and a tab opened afterwards is built with
     * it. Existing code is not re-indented — that is a formatting command, and this is not.
     */
    fun setIndentWidth(width: Int) {
        val style = IndentStyle.of(width)
        editorPreferences.indentWidth = style.width
        documents.forEach { it.editor.setIndentWidth(style.width) }
    }

    /** Test seam: the width the tab in front would use for its next Enter. */
    internal fun indentWidth(): Int = currentTab().editor.indentWidth()

    // ---- printing (ticket 07) -----------------------------------------------

    /**
     * Where the printer comes from. A factory rather than an instance because
     * `PrinterJob.getPrinterJob()` throws on a machine with no printing subsystem: asking at
     * menu-build time would take the whole window down over a feature nobody has used yet.
     */
    internal var printer: () -> Printer = { SystemPrinter() }

    val printAction: Action = action(
        "打印…",
        KeyStroke.getKeyStroke(KeyEvent.VK_P, menuShortcut)
    ) { printDocument() }

    /**
     * `文件 → 打印…`: the buffer in front, on paper.
     *
     * A document with no file prints too — the text is in memory, so there is nothing to save
     * first (that is the difference from IDLE, which has to write one to hand over a filename).
     * A cancelled dialog is silent by design: the user changed their mind, and a notice would
     * be reporting their own decision back at them.
     */
    fun printDocument() {
        val tab = currentTab()
        val document = PrintDocument(
            text = tab.editor.text(),
            title = tab.file?.name ?: PrintLayout.UNTITLED,
            font = tab.editor.textFont(),
            tabWidth = editorPreferences.indentWidth
        )
        val job = try {
            printer()
        } catch (failure: Exception) {
            reportPrintFailure(failure)
            return
        }
        try {
            if (!job.confirm()) return
            job.print(document)
            statusLabel.text = "已送打印"
        } catch (failure: Exception) {
            reportPrintFailure(failure)
        }
    }

    /** ADR-0041: the user gets the reason in one sentence, `app.log` keeps the detail. */
    private fun reportPrintFailure(failure: Exception) {
        val reason = failure.message?.takeIf { it.isNotBlank() } ?: failure::class.java.simpleName
        Log.write("[print] ${failure::class.java.name}: $reason")
        reportError("打印失败：$reason")
    }

    private fun buildMenuBar(): JMenuBar {
        val shortcut = menuShortcut

        val fileMenu = JMenu("文件").apply {
            add(item(newTabAction))
            add(item(closeTabAction))
            addSeparator()
            add(item(openAction))
            add(item(saveAction))
            add(item(saveAsAction))
            add(item(saveCopyAction))
            addSeparator()
            add(item(printAction))
            addSeparator()
            add(recentMenu)
            addSeparator()
            add(item(quitAction))
        }

        val editMenu = JMenu("编辑").apply {
            add(item(action("撤销", KeyStroke.getKeyStroke(KeyEvent.VK_Z, shortcut)) { currentTab().editor.undo() }))
            add(item(action("重做", KeyStroke.getKeyStroke(KeyEvent.VK_Y, shortcut)) { currentTab().editor.redo() }))
            addSeparator()
            add(item(action("剪切", KeyStroke.getKeyStroke(KeyEvent.VK_X, shortcut)) { currentTab().editor.cut() }))
            add(item(action("复制", KeyStroke.getKeyStroke(KeyEvent.VK_C, shortcut)) { currentTab().editor.copy() }))
            add(item(action("粘贴", KeyStroke.getKeyStroke(KeyEvent.VK_V, shortcut)) { currentTab().editor.paste() }))
            add(item(action("全选", KeyStroke.getKeyStroke(KeyEvent.VK_A, shortcut)) { currentTab().editor.selectAll() }))
            addSeparator()
            add(item(findAction))
            add(item(findNextAction))
            add(item(findPreviousAction))
            add(item(findSelectionAction))
            add(item(findInFilesAction))
            add(item(replaceAction))
            add(item(goToLineAction))
            addSeparator()
            add(item(expandWordAction))
            add(item(completionAction))
            add(item(callTipAction))
        }

        val formatMenu = JMenu("格式").apply {
            add(item(commentAction))
            add(item(indentAction))
            add(item(outdentAction))
            addSeparator()
            add(JCheckBoxMenuItem("保存时去除行尾空白", trimOnSave).apply {
                addActionListener { trimOnSave = isSelected }
                trimOnSaveItem = this
            })
        }

        // Ticket 04: the "how it looks" switches live together instead of being mixed into
        // 格式, which is about changing the text. IDLE keeps the same split in Options.
        val viewMenu = JMenu("视图").apply {
            add(lineNumbersItem())
            add(codeContextItem())
            add(zoomHeightItem())
            addSeparator()
            add(item(zoomInAction))
            add(item(zoomOutAction))
            add(item(resetZoomAction))
            addSeparator()
            add(item(settingsAction))
        }

        val runMenu = JMenu("运行").apply {
            add(item(runAction))
            add(item(runWithArgumentsAction))
            add(item(checkAction))
            add(item(stopAction))
            add(item(restartAction))
            addSeparator()
            add(item(sendToReplAction))
            add(item(resetAction))
            addSeparator()
            add(item(clearOutputAction))
        }

        val helpMenu = JMenu("帮助").apply {
            add(item(action("使用说明", null) { openHelp() }))
            add(item(action("快捷键…", KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0)) { openShortcuts() }))
            add(item(action("Kotlin 文档", null) { openKotlinDocs() }))
            add(item(contextHelpAction))
            addSeparator()
            add(item(action("关于 KTS IDLE", null) { openAbout() }))
        }

        return JMenuBar().apply {
            add(fileMenu)
            add(editMenu)
            add(formatMenu)
            add(viewMenu)
            add(runMenu)
            add(helpMenu)
        }
    }

    private fun cycleTab(step: Int) {
        if (documents.size < 2) return
        val from = tabs.selectedIndex
        val next = Math.floorMod(from + step, documents.size)
        selectTab(next)
    }

    private fun item(action: Action) = JMenuItem(action)

    /**
     * Tab switching used to reach the keyboard through a `标签` menu, whose accelerators did
     * the binding (ADR-0031). With the menu gone the keys have to be bound directly, or
     * removing a menu that only restates the tab strip would also remove the shortcuts.
     */
    private fun installWindowShortcuts() {
        val ctrl = KeyEvent.CTRL_DOWN_MASK
        bindWindowShortcut(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, ctrl), "ktsidle.nextTab") { cycleTab(1) }
        bindWindowShortcut(
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, ctrl or KeyEvent.SHIFT_DOWN_MASK),
            "ktsidle.previousTab"
        ) { cycleTab(-1) }
        for (slot in 1..9) {
            bindWindowShortcut(
                KeyStroke.getKeyStroke(KeyEvent.VK_1 + slot - 1, ctrl),
                "ktsidle.tab$slot"
            ) { selectTab(slot - 1) }
        }
    }

    /**
     * `WHEN_IN_FOCUSED_WINDOW` rather than `WHEN_FOCUSED`: the point is that the key works
     * while the caret is in the editor, the REPL input, or the find bar. The editor keeps its
     * own bindings for everything that acts on text.
     */
    private fun bindWindowShortcut(key: KeyStroke, name: String, body: () -> Unit) {
        getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(key, name)
        actionMap.put(
            name,
            object : AbstractAction() {
                override fun actionPerformed(event: ActionEvent) = body()
            }
        )
    }

    private fun action(name: String, accelerator: KeyStroke?, body: () -> Unit): Action =
        object : AbstractAction(name) {
            init {
                if (accelerator != null) putValue(ACCELERATOR_KEY, accelerator)
            }

            override fun actionPerformed(e: ActionEvent) = body()
        }

    private fun requestCloseThroughWindow() {
        val window = SwingUtilities.getWindowAncestor(this) as? JFrame ?: return
        window.dispatchEvent(java.awt.event.WindowEvent(window, java.awt.event.WindowEvent.WINDOW_CLOSING))
    }

    private fun setRunning(running: Boolean) {
        if (running) {
            replHadFocus = replInput.hasFocus()
            // Completion and call tips must not outlive the caret freeze: a run greys the
            // input, and a list of names for a session that is about to be busy is stale.
            closeTypingAids()
        }
        runAction.isEnabled = !running
        runWithArgumentsAction.isEnabled = !running
        // A Check during a Check would queue a second compile of a stale editor snapshot;
        // Stop stays lit because it is the way out of a stuck compile, and a Check is not a
        // run — the ticket's rule is that Stop must not go grey because of it.
        checkAction.isEnabled = !running
        sendToReplAction.isEnabled = !running
        resetAction.isEnabled = !running
        stopAction.isEnabled = running
        replInput.setInputEnabled(!running)
        if (!running) restoreReplFocus()
    }

    /**
     * The status bar is a projection of [SessionState], not of "is a task queued": during a
     * restart the queue is empty but the window must still say why nothing can run.
     */
    private fun showState(state: SessionState) {
        statusLabel.text = when (state) {
            // ADR-0039: the window at rest. Nothing has been asked for, so there is nothing
            // to report and no progress bar to spin — the four-second note belongs to
            // Starting, which begins the instant a child is actually spawned.
            SessionState.NotStarted -> "就绪"
            // The one wait with no output to watch. Naming the work and its usual cost is
            // the difference between "frozen" and "starting"; the bar says it is still going.
            SessionState.Starting -> "正在启动执行进程…（首次约 4 秒，编译器初始化）"
            SessionState.Ready -> "就绪"
            SessionState.Busy -> "运行中…"
            SessionState.Restarting -> "正在重启执行进程…（首次约 4 秒，编译器初始化）"
            is SessionState.Unavailable -> "执行进程不可用：${state.reason}"
        }
        busyBar.isVisible = state == SessionState.Starting || state == SessionState.Restarting
        // Stop must stay clickable whenever a submission is in flight — including the window
        // where a context change has retired the child and the queued script is waiting for a
        // fresh process to come up. The only case that disables it is a bare restart, which
        // has nothing to cancel (ADR-0023).
        stopAction.isEnabled = controller.isBusy || state == SessionState.Busy
    }

    /**
     * Disabling the focused input moves focus away; hand it back only when the user has not
     * moved focus somewhere meaningful in the meantime (for example into the editor).
     */
    private fun restoreReplFocus() {
        if (!replHadFocus) return
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        if (owner == null || owner === this) replInput.focusInput()
    }

    private fun notifyTitle() = onTitleChanged(documentTitle())

    private companion object {
        /** S8's Help target. Kotlin's own documentation, not a JetBrains product page. */
        val KOTLIN_DOCS: java.net.URI = java.net.URI.create("https://kotlinlang.org/docs/home.html")

        /** What the session label says before anything has run and after the session is gone. */
        const val SESSION_NONE = "会话：—"

        /**
         * The characters IDLE puts in front of its recent entries (`editor.py`'s `ulchars`).
         * Not a decimal counter: the 10th entry is `0` and the 11th is `A`. Twenty-one of them,
         * which is also where `RecentFiles.DEFAULT_LIMIT` comes from (tickets v5-09, v5-10).
         */
        const val RECENT_POSITIONS = "1234567890ABCDEFGHIJK"

        /** Says why the replace row stayed shut; the console is read-only (ADR-0019). */
        const val CONSOLE_READ_ONLY_REPLACE = "控制台只读，没有替换"

        fun defaultRunExecutor(): Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "kts-run").apply { isDaemon = true }
        }
    }
}
