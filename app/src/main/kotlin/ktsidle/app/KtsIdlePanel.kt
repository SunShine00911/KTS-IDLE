package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.LanguagePreference
import ktsidle.app.i18n.UiText
import ktsidle.app.editor.IndentStyle
import ktsidle.app.editor.ScriptEditor
import ktsidle.app.editor.Words
import ktsidle.app.repl.ReplInput
import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import ktsidle.core.KtsSession
import ktsidle.core.Log
import ktsidle.core.PathIdentity
import ktsidle.core.SessionState
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Desktop
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Font
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBoxMenuItem
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JProgressBar
import javax.swing.event.MenuEvent
import javax.swing.event.MenuListener
import javax.swing.JSplitPane
import javax.swing.JTabbedPane
import javax.swing.JToolBar
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent
import ktsidle.app.ui.Palette
import ktsidle.app.ui.action
import ktsidle.app.ui.askChoice
import ktsidle.app.ui.bindWindowKey

/** What the user decided when asked about a tab with unsaved edits. */
internal enum class CloseChoice { SAVE, DISCARD, CANCEL }

/** What to do when the file changed on disk while this tab held edits (ticket 10). */
internal enum class OverwriteChoice { OVERWRITE, DISCARD, SAVE_AS }

/**
 * Outcome of one save request. [SAVED_ELSEWHERE] is a completed save through Save As — the
 * tab is clean and rebound, so callers must not treat it as a cancellation.
 */
internal enum class WriteResult { WRITTEN, SAVED_ELSEWHERE, CANCELLED }

/** What to do when an idle tab's file changed on disk. */
internal enum class ExternalChangeChoice { RELOAD, KEEP }

/** What to do when an idle tab's file no longer exists (ticket 34). */
internal enum class DeletedChoice { CLOSE, SAVE_AS, KEEP }

/** A save captured on the event thread, waiting for its background write to land (ADR-0058). */
private data class PendingWrite(
    val tab: EditorTab,
    val request: Long,
    val target: File,
    val encoding: ScriptEncoding,
    val original: String,
    val diskText: String
)

/**
 * What a save continuation receives (ADR-0063): the outcome and the LF text that actually
 * reached disk, so a resumed run executes the snapshot instead of re-reading the buffer.
 * [snapshot] is null when the save was cancelled or failed.
 */
private data class SaveDelivery(val outcome: WriteResult, val snapshot: String?)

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
    private val runArguments: RunArguments = RunArguments(MemorySettings()),
    private val standardInput: StandardInput = StandardInput(MemorySettings()),
    private val recentFiles: RecentFiles = RecentFiles(MemorySettings()),
    /**
     * Shared by every text surface in this window (ADR-0043). The default is an in-memory
     * instance so tests and `--acceptance` never write the real registry; `IdleFrame` passes
     * the stored one.
     */
    private val textSize: TextSize = TextSize(),
    /**
     * The body font family, shared with the same surfaces as [textSize] (v8-03). Also an
     * in-memory default here; `IdleFrame` passes the stored one.
     */
    private val textFace: TextFace = TextFace(),
    /**
     * Window-level editor appearance (ticket 04): remembered across restarts, applied to every
     * tab including the ones opened later. In-memory by default so tests never touch the user's
     * registry; `IdleFrame` passes the stored one.
     */
    private val editorPreferences: EditorPreferences = EditorPreferences(MemorySettings()),
    /** Where Find in Files starts next time (ticket 01); per-user, like the run arguments. */
    private val searchPreferences: SearchPreferences = SearchPreferences(MemorySettings()),
    /**
     * Where Open and Save As start (ticket v4-06). In-memory by default so tests never write
     * the user's registry; `IdleFrame` passes the stored one.
     */
    private val dialogDirectories: DialogDirectories = DialogDirectories(),
    /**
     * The language the window is drawn in (ADR-0057). In-memory by default so a test panel
     * does not read or write the user's registry; `IdleFrame` passes the stored preference.
     */
    private val labels: AppText = UiText.current,
    private val languagePreference: LanguagePreference = LanguagePreference(MemorySettings()),
    /** Background file IO (ADR-0058); tests pass a `direct`-backed instance or a manual one. */
    private val documentIo: DocumentIo = DocumentIo()
) : JPanel(BorderLayout()) {

    private val console = ConsoleView(textSize, textFace, labels)
    private val controller = SessionController(
        session,
        console,
        executor,
        onRunningChanged = { running ->
            runOnEdt {
                setRunning(running)
                // Deferred scratch cleanups wait for a busy run to end (ADR-0063).
                if (!running) drainScratchDiscards()
            }
        },
        onStateChanged = { state -> runOnEdt { showState(state) } },
        onWaitingForInput = { waiting -> runOnEdt { waitingForInput(waiting) } },
        labels = labels
    )
    private val replInput = ReplInput(textSize, textFace, labels).apply {
        onSubmit = { submitRepl(it) }
        onEndInput = { endScriptInput() }
    }
    /**
     * The bar and everything about the current search. It asks for the editor per call
     * rather than holding one, so a tab switch cannot leave it on the tab that was in front.
     */
    private val find = FindController(
        bar = FindBar(labels).apply { isVisible = false },
        console = console,
        currentEditor = { currentTab().editor },
        holdsConsole = { consoleHasFocus() },
        report = { message -> statusLabel.text = message },
        notice = { message -> reportNotice(message) },
        labels = labels
    )
    private val menuShortcut = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx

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
        // ADR-0056: page titles name the individual tabs; the strip itself needs a name so
        // a tree walk can tell which page list it is looking at.
        accessibleContext.accessibleName = labels["panel.tabsName"]
    }

    /** Callbacks waiting on each tab's latest save (a newer request carries them forward). */
    private val saveCallbacks = mutableMapOf<EditorTab, MutableList<(SaveDelivery) -> Unit>>()

    /**
     * Writes currently in flight per tab (ADR-0061). While a write runs the disk is changing
     * because of *this* window: focus checks and overwrite checks against lastKnown would
     * mistake our own write for someone else's edit. Declared before `tabSet` because the
     * tab-change listener wired in `init` already consults it.
     */
    private val writesInFlight = mutableMapOf<EditorTab, Int>()

    /** The documents, their headers and their typing aids, kept in step in one place. */
    private val tabSet = TabSet(tabs, labels)

    private val statusLabel = chromeLabel(labels["panel.ready"])

    /**
     * Who the live session belongs to, kept on screen at all times (ADR-0032). The console
     * is one session for the whole window: after switching tabs the REPL still holds the
     * previous document's variables, and until this label existed the only clue was a notice
     * printed at the moment of the switch — which is exactly when the user was not looking.
     */
    private val sessionLabel = chromeLabel(labels["panel.sessionNone"], left = 0)

    /** Startup is the one wait with no output to watch; a moving bar says "still working". */
    private val busyBar = JProgressBar().apply {
        isIndeterminate = true
        isVisible = false
        isBorderPainted = false
        preferredSize = Dimension(72, 8)
        maximumSize = Dimension(72, 8)
        accessibleContext.accessibleName = labels["panel.progressName"]
    }
    /**
     * Cursor position (ticket 11). A separate label from [statusLabel] because the two say
     * unrelated things: one is "what the session is doing", the other is "where you are in
     * the document". Overloading the same label meant a run's status erased the position.
     */
    private val positionLabel = chromeLabel(labels.format("panel.position", 1, 1))

    /**
     * The encoding the document in front will be saved with (ADR-0055). Own label rather
     * than a transient status sentence: every session state change rewrites [statusLabel],
     * and the one fact the user needs before saving must not be erased by "Running…".
     */
    private val encodingLabel = chromeLabel("")
    private val statusBar = JPanel(BorderLayout()).apply {
        background = Palette.SURFACE_STRIP
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, Palette.RULE)
        preferredSize = Dimension(0, 26)
        add(statusLabel, BorderLayout.WEST)
        add(sessionLabel, BorderLayout.CENTER)
        add(
            JPanel(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
                isOpaque = false
                add(busyBar)
                add(encodingLabel)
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

    /**
     * Called when a deferred quit (waiting for a save, ADR-0058) has finished and the window
     * may dispose. A quit that needed no waiting fires it before `confirmQuit` returns.
     */
    var onCloseReady: () -> Unit = {}

    val runAction: Action = action(labels["action.run"], KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0)) { runCurrentScript() }
    /**
     * Ticket 08. `Ctrl+F5` rather than the ticket's `Shift+F5`: that binding is Stop and has
     * been since ticket 02, and moving a shipped accelerator would break the one shortcut a
     * user reaches for while a script is stuck.
     */
    val runWithArgumentsAction: Action = action(
        labels["action.runWithArgs"],
        KeyStroke.getKeyStroke(KeyEvent.VK_F5, menuShortcut)
    ) { runWithArguments() }
    /**
     * Ticket 13. `Ctrl+F9` is the compile-only binding every JetBrains IDE puts there, which
     * is where a Kotlin user's hand already goes when they want "does this even build".
     */
    val checkAction: Action = action(
        labels["action.check"],
        KeyStroke.getKeyStroke(KeyEvent.VK_F9, menuShortcut)
    ) { checkCurrentScript() }
    val stopAction: Action = action(
        labels["action.stop"],
        KeyStroke.getKeyStroke(KeyEvent.VK_F5, KeyEvent.SHIFT_DOWN_MASK)
    ) { stopRun() }.apply { isEnabled = false }
    val restartAction: Action = action(
        labels["action.restart"],
        KeyStroke.getKeyStroke(KeyEvent.VK_F5, KeyEvent.SHIFT_DOWN_MASK or menuShortcut)
    ) { restartSession() }
    val resetAction: Action = action(labels["action.reset"], KeyStroke.getKeyStroke(KeyEvent.VK_R, menuShortcut)) { resetSession() }
    val sendToReplAction: Action = action(
        labels["action.sendToRepl"],
        KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, menuShortcut)
    ) { sendSelectionToRepl() }
    val clearOutputAction: Action = action(labels["action.clearConsole"], null) { controller.clearOutput() }
    val zoomInAction: Action = action(labels["action.zoomIn"], KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, menuShortcut)) {
        zoomBy(1)
    }
    val zoomOutAction: Action = action(labels["action.zoomOut"], KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, menuShortcut)) {
        zoomBy(-1)
    }
    val resetZoomAction: Action = action(labels["action.resetZoom"], KeyStroke.getKeyStroke(KeyEvent.VK_0, menuShortcut)) {
        resetFontSize()
    }
    val newTabAction: Action = action(labels["action.newTab"], KeyStroke.getKeyStroke(KeyEvent.VK_T, menuShortcut)) { newScript() }
    val closeTabAction: Action =
        action(labels["action.closeTab"], KeyStroke.getKeyStroke(KeyEvent.VK_W, menuShortcut)) { closeCurrentTab() }
    val saveCopyAction: Action = action(
        labels["action.saveCopy"],
        KeyStroke.getKeyStroke(KeyEvent.VK_S, menuShortcut or KeyEvent.ALT_DOWN_MASK)
    ) { saveCopyAs() }
    val convertToUtf8Action: Action = action(labels["action.convertToUtf8"], null) { convertToUtf8() }

    /**
     * ADR-0055: the four ways to re-read a file, one per value of [ScriptEncoding]. No keys —
     * IDLE's `[EditorWindow] encoding` is a setting, not a command, and nothing here is worth
     * a global shortcut.
     */
    private val reopenMenu = JMenu(labels["mainMenu.reopenAs"]).apply {
        ScriptEncoding.rereadable.forEach { encoding ->
            add(item(action(labels.format("mainMenu.reopenAsEncoding", encoding.label), null) { reopenAs(encoding) }))
        }
    }
    private val convertToUtf8Item = JMenuItem(convertToUtf8Action)
    val openAction: Action = action(labels["action.open"], KeyStroke.getKeyStroke(KeyEvent.VK_O, menuShortcut)) {
        ScriptDialogs.chooseScriptToOpen(this@KtsIdlePanel, dialogDirectories, labels)?.let { loadScript(it) }
    }
    val saveAction: Action = action(labels["action.save"], KeyStroke.getKeyStroke(KeyEvent.VK_S, menuShortcut)) { saveScript() }
    val saveAsAction: Action = action(
        labels["action.saveAs"],
        KeyStroke.getKeyStroke(KeyEvent.VK_S, menuShortcut or KeyEvent.SHIFT_DOWN_MASK)
    ) { saveDocumentAs(currentTab()) { } }
    val quitAction: Action = action(labels["action.quit"], KeyStroke.getKeyStroke(KeyEvent.VK_Q, menuShortcut)) {
        requestCloseThroughWindow()
    }

    private val recentMenu = JMenu(labels["mainMenu.recent"])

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
            refreshEncodingStatus()
            notifyTitle()
            // Each tab has its own caret, so the position shown must be the new tab's.
            refreshCaret()
            // Switching to a tab is the moment the user could notice someone else's edit.
            tabSet.of(tabs.selectedComponent)?.let(::checkExternalChange)
            // The matches belonged to the tab that was open; search the new one.
            find.refreshIfShown()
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
        refreshEncodingStatus()
        installWindowShortcuts()
        add(split, BorderLayout.CENTER)
        add(statusBar, BorderLayout.SOUTH)
        refreshRecentMenu()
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
            ScriptEditor(textSize, textFace, labels).apply {
                setLineNumbersVisible(editorPreferences.lineNumbers)
                setCodeContextVisible(editorPreferences.codeContext)
                setIndentWidth(editorPreferences.indentWidth)
            },
            labels
        )
        tab.editor.onModified = { tabEdited(tab) }
        // Both callbacks read the *current* tab at fire time rather than capturing this one:
        // a background document still emits caret events after the user switched away, and
        // the status bar must describe what is on screen, not what emits the event.
        tab.editor.onCaretMoved = { line, column -> if (tab === currentTab()) showCaret(line, column) }
        tab.editor.onGoToLine = { goToLine() }
        tabSet.add(tab, onClose = { closeTab(tab) }, onSelect = {
            select(tab)
            tab.editor.focus()
        })
        attachTypingAids(tab)
        return tab
    }

    /**
     * Two typing aids per text surface: completion and call tip (tickets v6-02/03). Each
     * tab has its own text component, so each tab gets its own controllers, but both use the
     * same class — the lesson ADR-0047 records from find: two implementations, two feels.
     */
    private fun attachTypingAids(tab: EditorTab) {
        // Completion in a script editor must land as one recorded replacement, so Ctrl+Z
        // takes back only the candidate and keeps the prefix the user typed (ADR-0066).
        val completion = completionFor(tab.editor.textComponent()) { start, length, replacement ->
            tab.editor.replaceCompletion(start, length, replacement)
        }
        val callTip = callTipFor(tab.editor.textComponent())
        tabSet.attachAids(tab, completion, callTip)
        tab.editor.onCompleteRequested = { completion.forceOpen() }
        tab.editor.onCallTipRequested = { callTip.forceOpen() }
    }

    private fun completionFor(
        field: JTextComponent,
        replaceRange: ((Int, Int, String) -> Unit)? = null
    ) = CompletionController(
        field = field,
        canRequest = { controller.sessionState == SessionState.Ready && !controller.isBusy },
        request = { qualifier, answer ->
            controller.complete(qualifier) { names -> runOnEdt { answer(names) } }
        },
        labels = labels,
        onOpen = ::closeCallTips,
        replaceRange = replaceRange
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
        if (replAidsReady && focusIsInRepl()) replCompletion else tabSet.completionOf(currentTab())

    private fun activeCallTip(): CallTipController? =
        if (replAidsReady && focusIsInRepl()) replCallTip else tabSet.callTipOf(currentTab())

    private fun focusIsInRepl(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        return owner != null && SwingUtilities.isDescendingFrom(owner, replInput)
    }

    private fun closeCompletions() {
        tabSet.closeAids()
        if (replAidsReady) replCompletion.close()
    }

    private fun closeCallTips() {
        tabSet.closeAids()
        if (replAidsReady) replCallTip.close()
    }

    /** A run, a tab switch or a stop: every timer and popup goes away. */
    private fun closeTypingAids() {
        closeCompletions()
        closeCallTips()
    }

    internal fun tabCount(): Int = tabSet.size

    internal fun tabTitles(): List<String> = tabSet.titles()

    /** Test seam: the strip component of a tab, or null when the index is out of range. */
    internal fun tabHeader(index: Int): TabHeader? = tabSet.header(index)

    internal fun selectedTabIndex(): Int = tabs.selectedIndex

    internal fun currentTab(): EditorTab = tabSet.current()

    internal fun selectTab(index: Int) = tabSet.selectIndex(index)

    private fun select(tab: EditorTab) = tabSet.select(tab)

    // ---- status bar position and Help (ticket 11) ---------------------------

    private fun showCaret(line: Int, column: Int) {
        positionLabel.text = labels.format("panel.position", line, column)
    }

    /** Re-reads the caret of whichever tab is now in front. */
    private fun refreshCaret() {
        val tab = tabSet.of(tabs.selectedComponent) ?: return
        showCaret(tab.editor.caretLine(), tab.editor.caretColumn())
    }

    /** Test seam: what the status bar currently says about the cursor. */
    internal fun positionText(): String = positionLabel.text

    /** Test seam: the always-visible encoding label, independent of the session status. */
    internal fun encodingText(): String = encodingLabel.text

    /** Keeps the dedicated encoding label on the tab in front, so status messages cannot erase it. */
    private fun refreshEncodingStatus() {
        val tab = tabSet.of(tabs.selectedComponent) ?: tabSet.all().firstOrNull()
        encodingLabel.text = if (tab == null) "" else labels.format("panel.encodingStatus", tab.encoding.label)
    }

    /**
     * How a browser is opened. Replacing it is how the tests prove both paths: the one where
     * the URI is handed to the desktop, and the one where there is no desktop to hand it to.
     * It throws instead of returning a boolean so a real failure and a stubbed one fail alike.
     */
    internal var openBrowser: (java.net.URI) -> Unit = { uri ->
        if (!Desktop.isDesktopSupported() || !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
            throw UnsupportedOperationException(labels["panel.browserUnavailable"])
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
            statusLabel.text = labels["panel.docsOpened"]
        } catch (failure: Exception) {
            reportNotice(labels.format("panel.docsOpenFailed", KOTLIN_DOCS, failure.message ?: failure::class.simpleName))
        }
    }

    /**
     * Help → 快捷键. The rows are read off the menu bar plus the bindings that no longer have
     * a menu (ADR-0031), so the dialog cannot promise a key the app does not bind.
     */
    internal fun shortcutEntries(): List<ShortcutEntry> = menuShortcuts(menuBar) + windowShortcuts(labels)

    internal fun openShortcuts() {
        displayShortcuts(shortcutEntries())
    }

    /**
     * Test seam: a modal dialog would block the event thread the tests run on. Replacing this
     * is how they assert what the dialog would list.
     */
    internal var displayShortcuts: (List<ShortcutEntry>) -> Unit = { entries ->
        showShortcutReference(this, entries, labels)
    }

    /**
     * Help → 使用说明 (ticket 41). Offline by construction: the document is generated here,
     * the only live part is the shortcut table read off the menu bar.
     */
    internal fun openHelp() = displayHelp(HelpText.html(shortcutEntries(), About.version(labels), labels))

    private val helpWindow by lazy { HelpWindow(this, labels) }
    internal var displayHelp: (String) -> Unit = { html -> helpWindow.show(html) }

    /** Ticket 03: Shift+F1 looks up the word under the caret (IDLE's context help). */
    val contextHelpAction: Action = action(
        labels["action.contextHelp"],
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
            statusLabel.text = labels["panel.noWordUnderCaret"]
            return
        }
        openInBrowser(ContextHelp.uri(word), labels.format("panel.searchedWeb", word))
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
                labels.format("panel.uriOpenFailed", uri, failure.message ?: failure::class.simpleName)
            )
        }
    }

    /** Help → 关于 (ADR-0036): which version and which Kotlin line this copy is. */
    internal fun openAbout() = displayAbout()

    internal var displayAbout: () -> Unit = {
        JOptionPane.showMessageDialog(
            this,
            About.text(labels),
            labels.format("about.dialogTitle", About.NAME),
            JOptionPane.INFORMATION_MESSAGE
        )
    }

    /** Closes [tab], asking first when it holds unsaved edits. Returns false on cancel. */
    internal fun closeTab(tab: EditorTab): Boolean {
        if (tab.isDirty) {
            when (confirmClosePrompt(tab)) {
                CloseChoice.CANCEL -> return false
                CloseChoice.DISCARD -> Unit
                CloseChoice.SAVE -> {
                    select(tab)
                    // A cancelled save dialog means "do not close", not "close anyway". With
                    // a real IO thread the save finishes later and closes the tab then; this
                    // call reports false because the tab is not closed yet (ADR-0058).
                    var outcome: WriteResult? = null
                    saveDocument(tab) { saved ->
                        outcome = saved.outcome
                        if (saved.outcome == WriteResult.CANCELLED) return@saveDocument
                        // Typed into while the write was in flight (ADR-0061): the snapshot
                        // just saved is not the buffer any more, so ask again instead of
                        // closing the tab and dropping the newer text.
                        if (tab.isDirty) closeTab(tab) else finishCloseTab(tab)
                    }
                    return outcome != null && outcome != WriteResult.CANCELLED
                }
            }
        }
        finishCloseTab(tab)
        return true
    }

    private fun finishCloseTab(tab: EditorTab) {
        tabSet.forget(tab)
        // A closed document cannot be what the session answers to; the session itself stays
        // alive, so the label goes back to "no owner" rather than to the next tab's name.
        if (sessionOwner === tab) forgetSession()
        discardScratch(tab)
        // Closing the last tab is not quitting: the window stays usable.
        if (tabSet.size == 0) addTab()
        refreshTabTitles()
        notifyTitle()
        currentTab().editor.focus()
    }

    fun closeCurrentTab(): Boolean = closeTab(currentTab())

    /**
     * Everything the window asks before it goes away (ticket v4-02).
     *
     * The run comes first, deliberately: a dirty tab can still be cancelled one by one, but
     * a killed script cannot be brought back, and asking about saves first would let the
     * user make half a dozen decisions before being told the real news.
     *
     * A save still in flight defers the close (ADR-0058): this returns false, and
     * [onCloseReady] runs once the saves finish and everything passed. The kill itself is
     * not re-implemented here. Closing the window ends the JVM and the shutdown hook closes
     * the session (ADR-0023) — one way to stop a process, not two.
     */
    fun confirmQuit(): Boolean {
        if (controller.isBusy && !quitRunningPrompt(awaitingInput)) return false
        var outcome: Boolean? = null
        closeAll { closed ->
            outcome = closed
            if (closed) {
                // Popup windows hold native peers; they must be disposed before the main
                // window goes, or the JVM stays alive behind a closed frame (ADR-0061).
                closeTypingAids()
                onCloseReady()
            }
        }
        return outcome ?: false
    }

    /**
     * Asks about every dirty tab before the window closes, last tab first: a user who
     * cancels halfway should not discover that the earlier tabs were already closed.
     */
    fun confirmCloseAll(): Boolean {
        var outcome: Boolean? = null
        closeAll { outcome = it }
        return outcome ?: false
    }

    /**
     * Generation of the closing flow (ADR-0061). Each windowClosing starts a new chain; a
     * later chain replaces the earlier one, so cancelling the second close really cancels
     * the first chain's deferred save continuation too.
     */
    private var closeGeneration = 0L

    /** Set once a close flow has confirmed the window may go away (ADR-0063). */
    private var closeConfirmed = false

    private fun closeAll(onClosed: (Boolean) -> Unit) {
        val generation = ++closeGeneration
        val tabs = tabSet.all().asReversed()
        saveTabsForClose(tabs, 0) { closed ->
            if (generation != closeGeneration) return@saveTabsForClose
            // The window is going away and nothing will run from these again, so the
            // scratch file does not outlive the session that needed it (ADR-0033). A run
            // still busy defers the deletion until it ends; the shutdown hook also cleans
            // the fixed path on the way out (ADR-0063).
            if (closed) {
                closeConfirmed = true
                tabSet.all().forEach { tab ->
                    tab.scratchPath?.let { scratchDiscards += it }
                    tab.scratchPath = null
                }
                drainScratchDiscards()
            }
            onClosed(closed)
        }
    }

    private fun saveTabsForClose(tabs: List<EditorTab>, index: Int, onClosed: (Boolean) -> Unit) {
        if (index >= tabs.size) {
            onClosed(true)
            return
        }
        val tab = tabs[index]
        if (!tab.isDirty) {
            saveTabsForClose(tabs, index + 1, onClosed)
            return
        }
        when (confirmClosePrompt(tab)) {
            CloseChoice.CANCEL -> onClosed(false)
            CloseChoice.DISCARD -> saveTabsForClose(tabs, index + 1, onClosed)
            CloseChoice.SAVE -> {
                select(tab)
                saveDocument(tab) { saved ->
                    when {
                        saved.outcome == WriteResult.CANCELLED -> onClosed(false)
                        // Typed into during the write: ask again rather than dropping it.
                        tab.isDirty -> saveTabsForClose(tabs, index, onClosed)
                        else -> saveTabsForClose(tabs, index + 1, onClosed)
                    }
                }
            }
        }
    }

    private fun tabEdited(tab: EditorTab) {
        tab.editRevision++
        syncTabTitle(tab)
        if (tab === currentTab()) notifyTitle()
    }

    private fun syncTabTitle(tab: EditorTab) = tabSet.syncTitle(tab)

    private fun refreshTabTitles() {
        tabSet.syncTitles()
        refreshEncodingStatus()
    }

    // ---- document state -----------------------------------------------------

    fun scriptText(): String = currentTab().editor.text()

    fun setScriptText(source: String) = currentTab().editor.setText(source)

    /** True while a run, evaluation or reset is still in flight (used by the bundle acceptance). */
    val isBusy: Boolean get() = controller.isBusy

    /**
     * True while any file IO job is queued, running or waiting to deliver its completion
     * (ADR-0058). The acceptance harness waits on this before reading results that a file
     * step produced.
     */
    internal fun ioPending(): Boolean = !documentIo.isIdle()

    /** True while the running script is blocked on `readLine()` (ADR-0046 §5). */
    @Volatile
    private var awaitingInput = false

    fun documentTitle(): String {
        val tab = currentTab()
        return ScriptFiles.title(tab.file, tab.isDirty, labels)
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
        val untitled = tabSet.all().firstOrNull { it.file == null }
        if (untitled != null) {
            select(untitled)
            untitled.editor.focus()
            if (!untitled.isDirty) {
                // The placeholder from startup (or from closing the last tab) is already the
                // blank document the user asked for. Saying so beats doing nothing visible.
                statusLabel.text = labels["panel.alreadyBlank"]
                return
            }
            // It holds work, so it is a document the user wants to keep; it gets the name it
            // was going to need anyway, and New then starts from an actually blank page.
            saveDocumentAs(untitled) { saved ->
                if (saved.outcome == WriteResult.CANCELLED) statusLabel.text = labels["panel.untitledOnlyOne"]
                else startNewTab()
            }
            return
        }
        startNewTab()
    }

    private fun startNewTab() {
        select(addTab())
        notifyTitle()
        currentTab().editor.focus()
    }

    /**
     * Opens [file] in its own tab, or selects the tab that already has it. Reading the same
     * file twice must not produce two buffers that can drift apart.
     *
     * The read runs on the IO thread (ADR-0058); everything that touches the window happens
     * in [applyOpened] back on the event thread.
     */
    fun loadScript(file: File, onOpened: (EditorTab?) -> Unit = {}) {
        val open = tabSet.all().firstOrNull { it.isBoundTo(file) }
        if (open != null) {
            select(open)
            open.editor.focus()
            onOpened(open)
            return
        }
        statusLabel.text = labels.format("panel.opening", file.name)
        documentIo.submit({ ScriptFiles.load(file, text = labels) }) { result ->
            val loaded = result.getOrNull()
            if (loaded != null) {
                onOpened(applyOpened(file, loaded))
            } else {
                reportOpenFailure(file, result, onOpened)
            }
        }
    }

    /** Applies a completed read: binds a placeholder or a fresh tab, or reuses an open one. */
    private fun applyOpened(file: File, loaded: LoadedScript): EditorTab {
        val existing = tabSet.all().firstOrNull { it.isBoundTo(file) }
        if (existing != null) {
            select(existing)
            refreshEncodingStatus()
            statusLabel.text = openedStatus(file, loaded)
            existing.editor.focus()
            return existing
        }
        val source = loaded.text
        // The one empty untitled tab is a placeholder, not a document: opening a file into it
        // is what the user expects, and it keeps the tab bar from growing a blank page. Asked
        // at completion time: the user may have typed into it while the read was in flight.
        val placeholder = tabSet.all().firstOrNull {
            it.file == null && !it.isDirty && it.editor.text().isEmpty()
        }
        val tab = placeholder ?: addTab()
        tab.file = file
        tab.eol = loaded.eol
        tab.encoding = loaded.encoding
        tab.savedText = source
        tab.lastKnown = loaded.stamp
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
        // Prewarm with the arguments the document will actually run with; warming with an
        // empty line made the first Run rebuild the process and print a false reset banner.
        controller.prepare(file.absolutePath, Arguments.parse(tab.runArguments))
        // ADR-0038 promised a note when a file mixes CRLF and LF, because the next save
        // rewrites every line: the status bar is where the user can still decide not to.
        statusLabel.text = openedStatus(file, loaded)
        tab.editor.focus()
        return tab
    }

    /** Failure of an open read; an undecodable file gets the one encoding question. */
    private fun reportOpenFailure(file: File, result: Result<LoadedScript>, onOpened: (EditorTab?) -> Unit) {
        val failure = result.exceptionOrNull()
        if (failure == null) {
            onOpened(null)
            return
        }
        if (failure is UndecodableException) {
            openWithAskedEncoding(file, failure, onOpened)
            return
        }
        val reason = failure.message ?: labels["panel.unknownFailure"]
        statusLabel.text = labels.format("panel.openUnknownReason", file.name, reason)
        reportError(labels.format("panel.readUnknownReason", file.name, reason))
        onOpened(null)
    }

    /**
     * What the status bar says after an open: the encoding the tab decided on, and mixed line
     * endings. Both are "the save will write something you did not type", and the status bar is
     * the only place either can be seen before it happens (ADR-0038, ADR-0055).
     */
    private fun openedStatus(file: File, loaded: LoadedScript): String = buildString {
        append(labels.format("panel.openedStatus", file.name, loaded.encoding.label))
        if (loaded.mixedEol) append(labels.format("panel.mixedEol", loaded.eol.name))
    }

    /**
     * ADR-0055: the file is not UTF-8, and [failure] says which encoding would decode it.
     *
     * The question is asked on the event thread once the failed read has come back; if the
     * user accepts, the second read is another background job (ADR-0058). Cancelling or
     * having no fallback leaves no tab and writes nothing.
     */
    private fun openWithAskedEncoding(file: File, failure: UndecodableException, onOpened: (EditorTab?) -> Unit) {
        val fallback = failure.fallback
        if (fallback == null) {
            statusLabel.text = labels.format("panel.openUnknownReason", file.name, failure.detail)
            reportError(labels.format("panel.openFallbackHint", failure.message))
            onOpened(null)
            return
        }
        if (!encodingPrompt(file, fallback)) {
            statusLabel.text = labels.format("panel.notOpened", file.name)
            onOpened(null)
            return
        }
        statusLabel.text = labels.format("panel.opening", file.name)
        documentIo.submit({ ScriptFiles.load(file, fallback, labels) }) { result ->
            val loaded = result.getOrNull()
            if (loaded != null) {
                onOpened(applyOpened(file, loaded))
                return@submit
            }
            val again = result.exceptionOrNull()
            if (again is UndecodableException) {
                statusLabel.text = labels.format("panel.openUnknownReason", file.name, again.detail)
                reportError(again.message ?: labels.format("panel.cannotReopenFallback", fallback.label, file.name))
            } else {
                val reason = again?.message ?: labels["panel.unknownFailure"]
                statusLabel.text = labels.format("panel.openUnknownReason", file.name, reason)
                reportError(labels.format("panel.cannotReopenFallback", fallback.label, file.name))
            }
            onOpened(null)
        }
    }

    /**
     * Saves the current tab, asking for a name when there is none yet. True means the save was
     * accepted (not cancelled at a prompt); with a real IO thread the write may still be
     * finishing, and its success or failure is reported through the status bar and dialog.
     */
    fun saveScript(): Boolean {
        var outcome: WriteResult? = null
        saveDocument(currentTab()) { outcome = it.outcome }
        return outcome != WriteResult.CANCELLED
    }

    fun saveScriptTo(file: File) {
        writeTo(currentTab(), ScriptFiles.withKtsExtension(file)) { }
    }

    private fun saveDocument(tab: EditorTab, onDone: (SaveDelivery) -> Unit) {
        val file = tab.file
        if (file == null) saveDocumentAs(tab, onDone = onDone) else writeTo(tab, file, tab.encoding, onDone)
    }

    private fun saveDocumentAs(
        tab: EditorTab,
        encoding: ScriptEncoding = tab.encoding,
        onDone: (SaveDelivery) -> Unit
    ) {
        val chosen = chooseSaveTarget(tab.file)
        if (chosen == null) onDone(SaveDelivery(WriteResult.CANCELLED, null))
        else writeTo(tab, ScriptFiles.withKtsExtension(chosen), encoding, onDone)
    }

    /** What the IO thread returns after a save: the atomicity outcome and the new stamp. */
    private data class SaveDone(val outcome: SaveOutcome, val stamp: FileStamp?)

    /**
     * Writes [tab] into [target] (ADR-0058). Prompts and snapshotting happen on the event
     * thread; only [ScriptFiles.writeAtomically] and the stamp run on `kts-io`. The
     * completion commits on the event thread and [onDone] always runs there too.
     *
     * [encoding] defaults to the tab's own, which is what a plain save must use: a file that
     * was read as GB18030 goes back as GB18030 (ADR-0055). Only 「转存为 UTF-8」 passes
     * something else. A completion that is no longer the tab's latest request does not touch
     * the window and does not call its own [onDone]: its write did land, but a newer request
     * owns the tab's state — and when that newer request finishes, it delivers [onDone] with
     * its result together with every other continuation waiting on the same tab (ADR-0060).
     */
    private fun writeTo(
        tab: EditorTab,
        target: File,
        encoding: ScriptEncoding = tab.encoding,
        onDone: (SaveDelivery) -> Unit
    ) {
        confirmOverwrite(tab, target, encoding) { handled ->
            if (handled == null) beginWrite(tab, target, encoding, onDone) else onDone(handled)
        }
    }

    private fun beginWrite(tab: EditorTab, target: File, encoding: ScriptEncoding, onDone: (SaveDelivery) -> Unit) {
        // A new path is a new file's worth of risk: the chooser in save mode does not ask,
        // so a Save As onto yesterday's copy would replace it without a word (ticket v4-01).
        if (!confirmReplace(tab, target, labels["panel.saveDialogVerb"])) {
            onDone(SaveDelivery(WriteResult.CANCELLED, null))
            return
        }
        // Continuations pile up behind the latest request: if a newer save supersedes this
        // one, its completion delivers every waiting callback once the latest result lands.
        saveCallbacks.getOrPut(tab) { mutableListOf() } += onDone
        // Strip before writing, not while writing: the document has to change so one Ctrl+Z
        // can put the spaces back (ticket 05).
        if (trimOnSave) tab.editor.trimTrailingWhitespace()
        // ADR-0038: the file ends with a line break. What gets written is decided here, but
        // the buffer only catches up after the write succeeded — a failed save must not
        // leave the document modified, and typing during the write must not be overwritten.
        val original = tab.editor.text()
        val diskText = if (original.endsWith("\n")) original else original + "\n"
        val eol = tab.eol
        val request = nextWriteRequest(tab)
        statusLabel.text = labels.format("panel.saving", target.name)
        val pending = PendingWrite(tab, request, target, encoding, original, diskText)
        writesInFlight[tab] = (writesInFlight[tab] ?: 0) + 1
        documentIo.submit({
            val outcome = ScriptFiles.writeAtomically(target, diskText, eol, encoding, labels)
            SaveDone(outcome, ScriptFiles.stamp(target))
        }) { result ->
            commitWrite(pending, result)
        }
    }

    private fun commitWrite(pending: PendingWrite, result: Result<SaveDone>) {
        val tab = pending.tab
        val target = pending.target
        endWrite(tab)
        // A superseded write still landed on disk, but a newer write owns the tab: its
        // completion delivers every continuation, so waiting callers never hang. Read tokens
        // are separate, so a reload during a save cannot make the save look superseded.
        if (tab.writeRequest != pending.request) return
        if (tabSet.indexOf(tab) < 0) {
            deliverSave(tab, WriteResult.CANCELLED, null)
            return
        }
        val done = result.getOrNull()
        if (done == null) {
            reportWriteFailure(labels["panel.saveVerb"], labels["panel.saveVerb"], target, asFailure(result))
            deliverSave(tab, WriteResult.CANCELLED, null)
            return
        }
        // Asked before the write binds the tab to `target`: a first save or a Save As moves
        // the document to a new path, and its argument line has to move with it (ADR-0030).
        val rebinding = !tab.isBoundTo(target)
        val unchanged = tab.editor.text() == pending.original
        if (pending.diskText != pending.original && unchanged) tab.editor.ensureTrailingNewline()
        tab.file = target
        tab.encoding = pending.encoding
        tab.savedText = pending.diskText
        tab.lastKnown = done.stamp
        refreshTabTitles()
        notifyTitle()
        statusLabel.text = wrote(labels["panel.saved"], target, done.outcome)
        recentFiles.remember(target)
        refreshRecentMenu()
        // The old path keeps its own line: the file it names may still exist, and it is the
        // one that was actually run last. Only the new binding gets a copy.
        if (rebinding) {
            runArguments.remember(target, tab.runArguments)
            standardInput.remember(target, tab.stdin)
        }
        // A save is not a context switch (ADR-0026): this only reaches for an idle session.
        controller.prepare(target.absolutePath, Arguments.parse(tab.runArguments))
        deliverSave(tab, WriteResult.WRITTEN, pending.diskText)
    }

    private fun endWrite(tab: EditorTab) {
        val left = (writesInFlight[tab] ?: 1) - 1
        if (left <= 0) writesInFlight.remove(tab) else writesInFlight[tab] = left
    }

    /** Hands the one landed result to every continuation waiting on [tab]'s latest save. */
    private fun deliverSave(tab: EditorTab, outcome: WriteResult, snapshot: String?) {
        val delivery = SaveDelivery(outcome, snapshot)
        saveCallbacks.remove(tab)?.forEach { it(delivery) }
    }

    private fun asFailure(result: Result<*>): Exception {
        val failure = result.exceptionOrNull()
        return failure as? Exception ?: Exception(failure?.message ?: labels["panel.unknownFailure"], failure)
    }

    /**
     * Before overwriting, checks whether someone else wrote the file since this tab read it.
     * Only for the tab's own file: saving to a fresh path cannot destroy another version.
     *
     * The continuation receives null when the write may go ahead, or the final delivery
     * when this check already finished the save (cancelled, or handled through Save As).
     */
    private fun confirmOverwrite(
        tab: EditorTab,
        target: File,
        encoding: ScriptEncoding,
        onDone: (SaveDelivery?) -> Unit
    ) {
        if (!tab.isBoundTo(target)) {
            onDone(null)
            return
        }
        // Our own write is in flight (or just landed while its completion waits for the
        // EDT): the new stamp on disk is this window's, not a third party's.
        if ((writesInFlight[tab] ?: 0) > 0) {
            onDone(null)
            return
        }
        val known = tab.lastKnown
        if (known == null) {
            onDone(null)
            return
        }
        val now = ScriptFiles.stamp(target)
        if (now == known) {
            onDone(null)
            return
        }
        when (overwritePrompt(tab, now == null)) {
            OverwriteChoice.OVERWRITE -> onDone(null)
            OverwriteChoice.DISCARD -> onDone(SaveDelivery(WriteResult.CANCELLED, null))
            OverwriteChoice.SAVE_AS -> {
                // The save happened through the other path; this call must not write again.
                // The requested encoding travels with it: 「转存为 UTF-8」 then Save As must
                // still convert, not quietly write the old encoding to the new file.
                saveDocumentAs(tab, encoding) { saved ->
                    val outcome = if (saved.outcome == WriteResult.CANCELLED) {
                        WriteResult.CANCELLED
                    } else {
                        WriteResult.SAVED_ELSEWHERE
                    }
                    onDone(SaveDelivery(outcome, saved.snapshot))
                }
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
        val shared = tabSet.all().any { it !== tab && it.isBoundTo(target) }
        return replacePrompt(target, verb, shared)
    }

    /**
     * What the status bar says after a write succeeded: the verb, the file, and whether the
     * rename could be atomic (a filesystem that cannot rename says so instead of pretending).
     */
    private fun wrote(verb: String, target: File, outcome: SaveOutcome): String =
        "$verb ${target.name}" + if (outcome.atomic) "" else labels["panel.noAtomicSupport"]

    /**
     * A failed write, said twice on purpose: one line in the status bar, one dialog.
     *
     * [statusVerb] is what the action is called from the user's side ("保存"/"复制"), and
     * [dialogVerb] is what was done to the file ("保存"/"写入") — the two sentences have
     * always read that way, and this keeps both while deleting the copy-paste.
     */
    private fun reportWriteFailure(statusVerb: String, dialogVerb: String, target: File, failure: Exception) {
        val reason = failure.message ?: labels["panel.unknownFailure"]
        statusLabel.text = labels.format("panel.writeFailed", statusVerb, reason)
        reportError(labels.format("panel.cannotWrite", dialogVerb, target.name, reason))
    }

    /** `Save Copy As`: writes the text elsewhere and leaves the tab bound to its own file. */
    fun saveCopyAs() {
        val tab = currentTab()
        val chosen = chooseSaveTarget(tab.file) ?: return
        val target = ScriptFiles.withKtsExtension(chosen)
        if (!confirmReplace(tab, target, labels["panel.saveCopyVerb"])) return
        val source = tab.editor.text()
        val eol = tab.eol
        val encoding = tab.encoding
        statusLabel.text = labels.format("panel.saving", target.name)
        documentIo.submit({ ScriptFiles.writeAtomically(target, source, eol, encoding, labels) }) { result ->
            val outcome = result.getOrNull()
            if (outcome == null) {
                reportWriteFailure(labels["panel.copyVerb"], labels["panel.writeVerb"], target, asFailure(result))
                return@submit
            }
            statusLabel.text = wrote(labels["panel.copyTo"], target, outcome)
            recentFiles.remember(target)
            refreshRecentMenu()
        }
    }

    /**
     * Saves everything the console holds — folded middles included — as plain text
     * (ticket v4-04). The text goes out verbatim: it is a transcript, not a script, so
     * neither ADR-0038's trailing line break nor line-ending conversion applies.
     */
    fun saveConsoleAs() {
        val target = chooseConsoleTarget(currentTab().file) ?: return
        if (target.exists() && !replacePrompt(target, labels["panel.saveConsoleDialogVerb"], false)) return
        val transcript = console.fullText()
        statusLabel.text = labels.format("panel.saving", target.name)
        documentIo.submit({ ScriptFiles.writeAtomically(target, transcript, text = labels) }) { result ->
            val outcome = result.getOrNull()
            if (outcome == null) {
                reportWriteFailure(labels["panel.saveVerb"], labels["panel.writeVerb"], target, asFailure(result))
                return@submit
            }
            statusLabel.text = wrote(labels["panel.consoleSaved"], target, outcome)
        }
    }

    // ---- external changes (ticket 10) ---------------------------------------

    /** Called when the window regains focus: the file may have changed while we were away. */
    fun checkExternalChanges() = checkExternalChange(currentTab())

    private fun checkExternalChange(tab: EditorTab) {
        if (tabSet.indexOf(tab) < 0) return
        // Our own save is still landing: the disk is ahead of lastKnown by design (ADR-0061).
        if ((writesInFlight[tab] ?: 0) > 0) return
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
                    if (tabSet.indexOf(tab) >= 0) saveDocumentAs(tab) { }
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

    private fun nextReadRequest(tab: EditorTab): Long {
        tab.readRequest += 1
        return tab.readRequest
    }

    private fun nextWriteRequest(tab: EditorTab): Long {
        tab.writeRequest += 1
        return tab.writeRequest
    }

    private fun reload(tab: EditorTab) {
        val file = tab.file ?: return
        // Reloading is destructive on its own terms, so a dirty buffer gets its own question
        // instead of being folded into the three-way prompt above.
        if (tab.isDirty && !confirmDiscardPrompt(tab)) return
        val request = nextReadRequest(tab)
        val revision = tab.editRevision
        val before = statusLabel.text
        val opening = labels.format("panel.opening", file.name)
        statusLabel.text = opening
        // The tab already decided how to read this file; re-probing would silently change
        // that decision, and a GB18030 document would need the question again (ADR-0055).
        // Captured now: the worker only sees the snapshot, never a live tab field (ADR-0058).
        val encoding = tab.encoding
        documentIo.submit({ ScriptFiles.load(file, encoding, labels) }) { result ->
            if (tabSet.indexOf(tab) < 0 || tab.readRequest != request) {
                restoreIfStill(opening, before)
                return@submit
            }
            if (tab.editRevision != revision) {
                // Typing during the read wins: applying an older snapshot would discard it.
                restoreIfStill(opening, before)
                return@submit
            }
            val loaded = result.getOrNull()
            if (loaded == null) {
                val failure = result.exceptionOrNull()
                restoreIfStill(opening, before)
                reportError(labels.format("panel.cannotReload", file.name, failure?.message ?: labels["panel.unknownFailure"]))
                return@submit
            }
            applyReloaded(tab, file, loaded)
        }
    }

    /** Leaves a status line set by another action alone; only an abandoned "opening" is undone. */
    private fun restoreIfStill(opening: String, before: String) {
        if (statusLabel.text == opening) statusLabel.text = before
    }

    private fun applyReloaded(tab: EditorTab, file: File, loaded: LoadedScript) {
        val source = loaded.text
        tab.eol = loaded.eol
        tab.encoding = loaded.encoding
        tab.editor.setText(source)
        tab.savedText = source
        tab.lastKnown = loaded.stamp
        refreshTabTitles()
        notifyTitle()
        statusLabel.text = labels.format("panel.reloaded", file.name, loaded.encoding.label) + if (loaded.mixedEol) {
            labels.format("panel.mixedEol", loaded.eol.name)
        } else {
            ""
        }
    }

    /**
     * ADR-0055: re-read the file's bytes under [encoding]. This changes the *interpretation*
     * and writes nothing, which is what makes it safe to try: a wrong guess costs a click, not
     * the file. Unsaved edits are asked about first, because the buffer is replaced.
     */
    fun reopenAs(encoding: ScriptEncoding) {
        val tab = currentTab()
        val file = tab.file
        if (file == null) {
            statusLabel.text = labels["panel.untitledNoEncoding"]
            return
        }
        if (tab.isDirty && !confirmDiscardPrompt(tab)) return
        val request = nextReadRequest(tab)
        val revision = tab.editRevision
        val before = statusLabel.text
        val opening = labels.format("panel.opening", file.name)
        statusLabel.text = opening
        documentIo.submit({ ScriptFiles.load(file, encoding, labels) }) { result ->
            if (tabSet.indexOf(tab) < 0 || tab.readRequest != request) {
                restoreIfStill(opening, before)
                return@submit
            }
            if (tab.editRevision != revision) {
                restoreIfStill(opening, before)
                return@submit
            }
            val loaded = result.getOrNull()
            if (loaded == null) {
                val failure = result.exceptionOrNull()
                statusLabel.text = labels.format("panel.cannotReopenEncoding", encoding.label, file.name)
                reportError(
                    labels.format(
                        "panel.cannotReopenEncodingReason",
                        encoding.label,
                        file.name,
                        failure?.message ?: labels["panel.unknownFailure"]
                    )
                )
                return@submit
            }
            tab.encoding = loaded.encoding
            tab.eol = loaded.eol
            tab.editor.setText(loaded.text)
            tab.savedText = loaded.text
            tab.lastKnown = loaded.stamp
            refreshTabTitles()
            notifyTitle()
            statusLabel.text = openedStatus(file, loaded)
        }
    }

    /**
     * ADR-0055: the one action that changes a file's bytes — same characters, written as
     * UTF-8. Nothing can be lost (UTF-8 encodes every code point), and it is what a user with
     * a folder of GBK scripts actually wants: after this the file lives in git like the rest.
     */
    fun convertToUtf8() {
        val tab = currentTab()
        val file = tab.file
        if (file == null || tab.encoding == ScriptEncoding.UTF8) {
            statusLabel.text = labels["panel.alreadyUtf8"]
            return
        }
        writeTo(tab, file, ScriptEncoding.UTF8) { saved ->
            if (saved.outcome == WriteResult.WRITTEN || saved.outcome == WriteResult.SAVED_ELSEWHERE) {
                val target = tab.file ?: file
                statusLabel.text = labels.format("panel.convertedUtf8", target.name)
            }
        }
    }

    // ---- recent files -------------------------------------------------------

    private fun refreshRecentMenu() {
        recentMenu.removeAll()
        // Ticket 40: a script deleted outside the window must not keep a place in the menu;
        // pruning happens here rather than in the store so `list()` stays a pure read.
        val files = recentFiles.prune()
        if (files.isEmpty()) {
            recentMenu.add(JMenuItem(labels["panel.noRecent"]).apply { isEnabled = false })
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
            reportNotice(labels.format("panel.recentGone", file.path))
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
        documentForRun(tab) { targetTab, target, source -> startRun(targetTab, target, source, args, stdin) }
    }

    private fun startRun(tab: EditorTab, target: File, source: String, args: List<String>, stdin: String?) {
        rememberSession(tab, target, args)
        controller.runScript(source, target.absolutePath, args, tab.displayName, stdin ?: tab.stdin) { result ->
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
        sessionOwnerName = if (tab.file == null) labels.format("panel.scratchName", Scratch.FILE_NAME) else tab.displayName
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
        val detail = RunBlocks.arguments(sessionArgs).let {
            if (it.isEmpty()) "" else labels.format("panel.sessionArgsDetail", it)
        }
        sessionLabel.text = if (owner == null) {
            labels["panel.sessionNone"]
        } else {
            labels.format("panel.sessionLabel", owner, detail)
        }
        sessionLabel.toolTipText = if (owner == null) {
            labels["panel.noSession"]
        } else {
            labels["panel.sessionExplain"]
        }
        tabSet.all().forEach { tab -> tabSet.headerOf(tab)?.setSessionOwner(tab === sessionOwner) }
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
        val tab = currentTab()
        // The dialog waits for the save: cancelling the save cancels the whole action, and
        // Save As is what gave an untitled document its path, so the line has to land under
        // the path the run will actually use.
        documentForRun(tab) { targetTab, target, source ->
            val inputs = argumentsPrompt(targetTab.runArguments, targetTab.stdin) ?: return@documentForRun
            targetTab.runArguments = inputs.arguments
            targetTab.stdin = inputs.stdin
            runArguments.remember(targetTab.file, inputs.arguments)
            standardInput.remember(targetTab.file, inputs.stdin)
            startRun(targetTab, target, source, Arguments.parse(inputs.arguments), inputs.stdin)
        }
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
        documentForRun(tab, labels["panel.checkName"]) { targetTab, target, source ->
            controller.check(source, target.absolutePath, targetTab.displayName) { errors ->
                runOnEdt { targetTab.editor.showDiagnostics(errors) }
            }
        }
    }

    /**
     * Every run and check needs a real path: `__FILE__` must point at it (ADR-0024), and a
     * dirty document has to reach disk first or the script would read stale contents.
     * [onReady] runs on the event thread once a path exists and the save, if any, succeeded
     * (ADR-0058); a cancelled or failed save never calls it.
     *
     * An untitled document no longer stops to ask for a name (ADR-0032). It is written to
     * the scratch file and run from there; the tab stays untitled, so Save As still decides
     * what the document becomes. If the scratch file cannot be written the old Save As rule
     * comes back, with a notice saying why.
     */
    private fun documentForRun(
        tab: EditorTab,
        actionLabel: String = labels["panel.runName"],
        onReady: (EditorTab, File, String) -> Unit
    ) {
        val file = tab.file
        if (file == null) {
            documentForUntitled(tab, actionLabel, onReady)
            return
        }
        if (!tab.isDirty) {
            onReady(tab, file, tab.editor.text())
            return
        }
        saveDocument(tab) { saved ->
            // A Save As after an external change rebinds the tab; run the file and snapshot
            // that actually landed (ADR-0063), never the buffer typed into meanwhile.
            val target = tab.file
            val source = saved.snapshot
            if (saved.outcome != WriteResult.CANCELLED && target != null && source != null) {
                onReady(tab, target, source)
            }
        }
    }

    /**
     * Untitled: scratch file first, and Ask-for-a-name only if the scratch write failed. A
     * successful scratch run does not count as a save — the tab stays dirty and untitled.
     */
    private fun documentForUntitled(tab: EditorTab, actionLabel: String, onReady: (EditorTab, File, String) -> Unit) {
        runScratch(tab) { scratch, source ->
            if (scratch != null && source != null) {
                onReady(tab, scratch, source)
                return@runScratch
            }
            saveDocumentAs(tab) { saved ->
                val file = tab.file
                val text = saved.snapshot
                if (saved.outcome == WriteResult.CANCELLED) {
                    statusLabel.text = labels.format("panel.saveBeforeRun", actionLabel)
                } else if (file != null && text != null) {
                    onReady(tab, file, text)
                }
            }
        }
    }

    /**
     * Writes the untitled document to the scratch path on the IO thread. Null — leaving the
     * caller to fall back to Save As — when the disk refuses, because running from a path
     * that is not there would report `__FILE__` pointing at nothing.
     *
     * Completion hands back both the path and the exact [source] written (ADR-0063), so the
     * run starts from that snapshot rather than whatever the buffer holds by then.
     */
    private fun runScratch(tab: EditorTab, onDone: (File?, String?) -> Unit) {
        val source = tab.editor.text()
        val before = statusLabel.text
        val request = ++scratchSequence
        tab.scratchRequest = request
        scratchPending++
        statusLabel.text = labels.format("panel.saving", Scratch.FILE_NAME)
        documentIo.submit({ scratchProvider(source) }) { result ->
            scratchPending--
            try {
                val target = result.getOrNull()
                // A newer scratch write owns the tab; this completion must not touch its state.
                if (tab.scratchRequest != request) return@submit
                if (tabSet.indexOf(tab) < 0 || closeConfirmed) {
                    // The tab closed, or the window is already going away, while the scratch
                    // write was in flight: clean up only when no newer run or live tab is
                    // using the shared path any more (ADR-0033), and never start a run.
                    if (target != null) discardScratchFile(target, tab)
                    return@submit
                }
                if (target == null) {
                    val failure = result.exceptionOrNull()
                    val reason = failure?.message ?: failure?.let { it::class.simpleName } ?: labels["panel.unknownFailure"]
                    restoreIfStill(labels.format("panel.saving", Scratch.FILE_NAME), before)
                    reportNotice(labels.format("panel.scratchWriteFailed", reason))
                    onDone(null, null)
                    return@submit
                }
                tab.scratchPath = target
                if (!scratchNoticeShown) {
                    scratchNoticeShown = true
                    console.appendNotice(labels.format("panel.scratchRunNotice", target.path))
                }
                onDone(target, source)
            } finally {
                if (scratchPending == 0) drainScratchDiscards()
            }
        }
    }

    /** Test seam for the scratch write; the default is the user's `~/.kts-idle/temp.kts`. */
    internal var scratchProvider: (String) -> File = { source ->
        Scratch.write(source, File(System.getProperty("user.home")), labels)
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
        val path = tab.scratchPath ?: return
        discardScratchFile(path, tab)
    }

    /**
     * Deletes a shared scratch path only when nothing can still be reading it: no run in
     * flight, no scratch write queued, and no other tab pointing at the same path. A path
     * that cannot be deleted yet is remembered and retried when the panel becomes idle
     * (ADR-0063), so a run that ends after its tab closed does not leave residue behind.
     */
    private fun discardScratchFile(path: File, owner: EditorTab) {
        if (isBusy || scratchPending > 0 || scratchHeldBy(path, owner)) {
            scratchDiscards += path
            return
        }
        scratchDiscards -= path
        discardScratchNow(path)
    }

    /**
     * Retries deferred scratch discards once nothing can be reading them. A path still
     * pointed at by a live tab stays queued until that last holder closes (ADR-0063).
     */
    private fun drainScratchDiscards() {
        if (scratchDiscards.isEmpty() || isBusy || scratchPending > 0) return
        val iterator = scratchDiscards.iterator()
        while (iterator.hasNext()) {
            val path = iterator.next()
            if (scratchHeldBy(path)) continue
            iterator.remove()
            discardScratchNow(path)
        }
    }

    /** Whether a live tab other than [owner] still points at the shared scratch [path]. */
    private fun scratchHeldBy(path: File, owner: EditorTab? = null): Boolean =
        tabSet.all().any { it !== owner && it.scratchPath == path }

    private fun discardScratchNow(path: File) {
        documentIo.submit({ Scratch.discard(path) }) { }
    }

    /** Scratch paths that could not be deleted yet; retried when the panel is idle. */
    private val scratchDiscards = mutableSetOf<File>()

    /** The scratch path is worth explaining once, not on every F5. */
    private var scratchNoticeShown = false

    /** Sequence and in-flight count for scratch writes: the path is shared by every untitled tab. */
    private var scratchSequence = 0L
    private var scratchPending = 0

    /** Test seam: what the status bar says about the live session. */
    internal fun sessionText(): String = sessionLabel.text

    /** Test seam: whether the startup indicator is moving. */
    internal fun busyIndicatorVisible(): Boolean = busyBar.isVisible

    /** Test seams for the typing aids: the window, not the popup, is what a headless test sees. */
    internal fun completionVisible(): Boolean = tabSet.completionOf(currentTab())?.isOpen == true

    internal fun completionShown(): List<String> = tabSet.completionOf(currentTab())?.shown ?: emptyList()

    internal fun callTipVisible(): Boolean = tabSet.callTipOf(currentTab())?.isShowing == true

    internal fun callTipShown(): String? = tabSet.callTipOf(currentTab())?.shown

    internal fun replCompletionVisible(): Boolean = replAidsReady && replCompletion.isOpen

    internal fun replCallTipVisible(): Boolean = replAidsReady && replCallTip.isShowing

    // ---- test seams for modal dialogs ---------------------------------------

    /** Returns the raw argument line and standard input, or null when the user cancels. */
    internal var argumentsPrompt: (String, String) -> ScriptDialogs.RunInputs? = { args, stdin ->
        ScriptDialogs.askRunInputs(this, args, stdin, labels)
    }

    /** Which choice the user made about an unsaved tab. */
    internal var confirmClosePrompt: (EditorTab) -> CloseChoice = { tab -> askCloseChoice(tab) }

    /** Where "save as" points; null when the user cancels. */
    internal var chooseSaveTarget: (File?) -> File? = { current ->
        ScriptDialogs.chooseScriptToSave(this, current, dialogDirectories, labels)
    }

    /** The file vanished from disk while the tab held it (ticket 34). */
    internal var fileDeletedPrompt: (EditorTab) -> DeletedChoice = { tab ->
        val choice = askChoice(
            this,
            labels.format("dialog.deletedBody", tab.displayName),
            labels["dialog.deletedTitle"],
            arrayOf(labels["dialog.closeTab"], labels["dialog.saveAs"], labels["dialog.keepContent"]),
            initial = labels["dialog.keepContent"],
            optionType = JOptionPane.YES_NO_CANCEL_OPTION
        )
        when (choice) {
            0 -> DeletedChoice.CLOSE
            1 -> DeletedChoice.SAVE_AS
            else -> DeletedChoice.KEEP
        }
    }

    /** The file changed on disk while the tab was open. */
    internal var externalChangePrompt: (EditorTab) -> ExternalChangeChoice = { tab ->
        val reload = askChoice(
            this,
            labels.format("dialog.externallyModified", tab.displayName),
            labels["dialog.externallyModifiedTitle"],
            arrayOf(labels["dialog.reload"], labels["dialog.keepCurrent"]),
            initial = labels["dialog.reload"],
            messageType = JOptionPane.QUESTION_MESSAGE
        )
        if (reload == 0) ExternalChangeChoice.RELOAD else ExternalChangeChoice.KEEP
    }

    /** The tab is dirty and reloading would throw those edits away. */
    internal var confirmDiscardPrompt: (EditorTab) -> Boolean = { tab ->
        JOptionPane.showConfirmDialog(
            this,
            labels.format("dialog.reloadDiscard", tab.displayName),
            labels["dialog.reloadDiscardTitle"],
            JOptionPane.YES_NO_OPTION,
            JOptionPane.WARNING_MESSAGE
        ) == JOptionPane.YES_OPTION
    }

    /**
     * The file is not UTF-8, but [ScriptEncoding] would decode it (ADR-0055). One question,
     * defaulting to "open": the alternative is a click on every legacy file, and the tab
     * remembers the answer for as long as it holds the file. The sentence says the part that
     * is not obvious — opening writes nothing, but later saves will.
     */
    internal var encodingPrompt: (File, ScriptEncoding) -> Boolean = { file, fallback ->
        askChoice(
            this,
            labels.format("dialog.encodingQuestion", file.name, fallback.label) +
                labels.format("dialog.encodingQuestionTail", fallback.label),
            labels["dialog.encodingTitle"],
            arrayOf(labels.format("dialog.openAsEncoding", fallback.label), labels["dialog.cancel"]),
            messageType = JOptionPane.QUESTION_MESSAGE
        ) == 0
    }

    /** The file changed on disk and is about to be overwritten by this save. */
    internal var overwritePrompt: (EditorTab, Boolean) -> OverwriteChoice = { tab, deleted ->
        val message = if (deleted) {
            labels.format("dialog.deletedSaveAs", tab.displayName)
        } else {
            labels.format("dialog.modifiedOnSave", tab.displayName)
        }
        val options = if (deleted) {
            arrayOf(labels["dialog.saveAs"], labels["dialog.discard"])
        } else {
            arrayOf(labels["dialog.overwrite"], labels["dialog.discard"], labels["dialog.saveAs"])
        }
        val choice = askChoice(
            this,
            message,
            labels["dialog.externallyModifiedTitle"],
            options,
            optionType = JOptionPane.YES_NO_CANCEL_OPTION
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
            append(labels.format("dialog.saveAsVariant", verb, target.name))
            if (shared) append(labels["dialog.saveAsOtherTab"])
        }
        askChoice(
            this,
            message,
            labels["dialog.fileExists"],
            arrayOf(labels["dialog.overwrite"], labels["dialog.cancel"]),
            initial = labels["dialog.cancel"]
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
            labels["dialog.quitAwaitingInput"]
        } else {
            labels["dialog.quitRunning"]
        }
        askChoice(
            this,
            message,
            labels["dialog.scriptRunning"],
            arrayOf(labels["dialog.quitAndTerminate"], labels["dialog.cancel"]),
            initial = labels["dialog.cancel"]
        ) == 0
    }

    /** Where the console's own text goes; null when the user cancels (ticket v4-04). */
    internal var chooseConsoleTarget: (File?) -> File? = { current ->
        ScriptDialogs.chooseConsoleSave(this, current, dialogDirectories, labels)
    }

    /** Failure and notice dialogs, so a headless test never opens a window. */
    internal var reportError: (String) -> Unit = { message ->
        JOptionPane.showMessageDialog(this, message, labels["dialog.errorTitle"], JOptionPane.ERROR_MESSAGE)
    }

    internal var reportNotice: (String) -> Unit = { message ->
        JOptionPane.showMessageDialog(this, message, labels["dialog.noticeTitle"], JOptionPane.INFORMATION_MESSAGE)
    }

    private fun askCloseChoice(tab: EditorTab): CloseChoice {
        val choice = askChoice(
            this,
            labels.format("dialog.unsavedClose", tab.displayName),
            labels["dialog.unsavedCloseTitle"],
            arrayOf(labels["dialog.save"], labels["dialog.dontSave"], labels["dialog.cancel"]),
            initial = labels["dialog.save"],
            optionType = JOptionPane.YES_NO_CANCEL_OPTION,
            messageType = JOptionPane.QUESTION_MESSAGE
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
        if (awaitingInput) return answerScript(line)
        if (controller.isBusy || line.isBlank()) return false
        console.appendInput(replInput.echoPrompt() + replInput.echoText(line) + "\n")
        controller.evaluate(line) { result ->
            runOnEdt { replInput.settle(line, incomplete = result.incomplete) }
        }
        return true
    }

    /**
     * Accepted only when a read is actually blocked: a second Enter racing the window's "no
     * longer waiting" update is refused instead of queued for the script's next readLine
     * (ADR-0061).
     */
    private fun answerScript(line: String): Boolean {
        if (!controller.sendInput(line)) return false
        console.appendInput(replInput.echoPrompt() + line + "\n")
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
            statusLabel.text = labels["dialog.awaitingInput"]
            replInput.focusInput()
        } else {
            statusLabel.text = if (controller.isBusy) labels["panel.running"] else labels["panel.ready"]
        }
    }

    /** Esc: the script's stream ends here, `readLine()` answers null from now on. */
    private fun endScriptInput() {
        if (!awaitingInput) return
        console.appendNotice(labels["panel.scriptInputEnded"])
        controller.endInput()
    }

    /** Test seam: whether the window is offering the line to a script rather than the shell. */
    internal fun isAwaitingInput(): Boolean = awaitingInput

    /** Test seams: the shell input and the console, so UI wiring can be asserted. */
    internal fun replInputArea(): ReplInput = replInput

    /** Test seam: the console pane, so folding and searching can be driven from outside. */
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
        val owner = tabSet.all().firstOrNull {
            it.isBoundTo(path) || it.ranFrom(path) ||
                (bare && it.file?.name?.let { name -> PathIdentity.same(name, path) } == true)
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
                add(find.bar, BorderLayout.NORTH)
                add(tabs, BorderLayout.CENTER)
            },
            BorderLayout.CENTER
        )
    }

    // ---- find, replace, go to line (ticket 05) --------------------------------

    val findAction: Action = action(labels["mainMenu.find"], KeyStroke.getKeyStroke(KeyEvent.VK_F, menuShortcut)) {
        showFind(replacing = false)
    }

    /**
     * S4: Edit → 展开词. It reuses words the buffer already holds, so it is not the
     * "completion" ADR-0007 ruled out (ADR-0040).
     */
    val expandWordAction: Action = action(
        labels["mainMenu.expandWord"],
        KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, InputEvent.ALT_DOWN_MASK)
    ) { currentTab().editor.expandWord() }
    val replaceAction: Action = action(labels["mainMenu.replace"], KeyStroke.getKeyStroke(KeyEvent.VK_H, menuShortcut)) {
        showFind(replacing = true)
    }
    val findNextAction: Action = action(labels["action.findNext"], KeyStroke.getKeyStroke(KeyEvent.VK_F3, 0)) {
        find.next(forward = true)
    }
    val findPreviousAction: Action = action(
        labels["action.findPrevious"],
        KeyStroke.getKeyStroke(KeyEvent.VK_F3, KeyEvent.SHIFT_DOWN_MASK)
    ) { find.next(forward = false) }

    /**
     * `Ctrl+F3` (ticket 39): search for what is selected, with no trip through the clipboard.
     *
     * Focus stays in the editor — the user asked to look at the text, not to edit the query,
     * so this deliberately does not go through [showFind] (which puts the caret in the box).
     */
    val findSelectionAction: Action = action(
        labels["action.findSelection"],
        KeyStroke.getKeyStroke(KeyEvent.VK_F3, menuShortcut)
    ) { findSelection() }
    val goToLineAction: Action = action(labels["action.goToLine"], KeyStroke.getKeyStroke(KeyEvent.VK_G, menuShortcut)) {
        goToLine()
    }
    /**
     * Ticket 01: `Alt+F3` is IDLE's binding for Find in Files, and it collides with nothing —
     * `F3` is Find Next and `Ctrl+F3` is "find the selection".
     */
    val findInFilesAction: Action = action(
        labels["action.findInFiles"],
        KeyStroke.getKeyStroke(KeyEvent.VK_F3, InputEvent.ALT_DOWN_MASK)
    ) { openFindInFiles() }
    val commentAction: Action = action(labels["action.comment"], KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, menuShortcut)) {
        currentTab().editor.toggleComment()
    }
    val indentAction: Action = action(labels["action.indent"], null) { currentTab().editor.indentSelection() }
    val outdentAction: Action = action(labels["action.outdent"], null) { currentTab().editor.outdentSelection() }

    /**
     * v8-01. The whole document, not the selection: IDLE's `Rstrip` walks every line and then
     * folds the file end. No accelerator, because `config-keys.def` gives `rstrip` none.
     */
    val rstripAction: Action = action(labels["action.rstrip"], null) { currentTab().editor.rstripDocument() }

    /**
     * Tickets v6-02/03. Both live in the Edit menu because that is where IDLE puts them, and
     * the menu is the shortcut registry (ADR-0031): the same action is bound on the editor
     * and on the REPL input, so the key works wherever the caret is.
     */
    val completionAction: Action = action(labels["action.showCompletion"], KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, menuShortcut)) {
        activeCompletion()?.forceOpen()
    }
    val callTipAction: Action = action(
        labels["action.showCallTip"],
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

    /** Seam: headless tests cannot take keyboard focus, so they say where the keyboard is. */
    internal var consoleHasFocus: () -> Boolean = { preferredFocusInConsole() }

    /** Seam: the edit menu routes by this keyboard focus owner (ADR-0063). */
    internal var editFocusOwner: () -> Component? = {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
    }

    /** Seam: where the edit menu writes text it copied from the console; headless has no clipboard. */
    internal var writeClipboard: (String) -> Unit = { text ->
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }

    private fun preferredFocusInConsole(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return false
        // The REPL input line lives inside the console panel, so "descendant of the console"
        // would answer yes while the user is typing a command — and F3 would search the output
        // above the line they are looking at.
        return console.find.holdsKeyboard(owner)
    }

    /** Opens the bar (or reopens it) on whichever text the keyboard is pointing at. */
    fun showFind(replacing: Boolean) = find.show(replacing)

    fun hideFind() = find.close()

    /** `Ctrl+F3`: search for the selection without putting the caret in the query field. */
    fun findSelection() = find.selectFromSelection()

    internal fun findBarView(): FindBar = find.bar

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
        val options = find.options()
        displayFindInFiles(
            FindInFilesWindow.FindInFilesRequest(
                directory,
                searchPreferences.glob,
                query,
                caseSensitive = options.caseSensitive,
                wholeWord = options.wholeWord,
                regex = options.regex,
                recurse = searchPreferences.recurse
            )
        )
    }

    /** The one Find in Files window this panel reuses instead of spawning a new one per Alt+F3. */
    private var findInFilesWindow: FindInFilesWindow? = null

    /** Test seam: a modeless dialog would still need a display; tests assert what it was given. */
    internal var displayFindInFiles: (FindInFilesWindow.FindInFilesRequest) -> Unit = { request ->
        val open = findInFilesWindow?.takeIf { it.isDisplayable }
        if (open != null) {
            open.reopen(request)
        } else {
            findInFilesWindow = FindInFilesWindow(
                SwingUtilities.getWindowAncestor(this),
                request,
                searchPreferences,
                ::openHit
            ).also { it.isVisible = true }
        }
    }

    /**
     * A hit lands in the tab that already holds the file, or opens one. Opening can fail the
     * same ways a manual open fails (not UTF-8, gone), and the status bar has already said so.
     */
    internal fun openHit(hit: FileHit) {
        val already = tabSet.all().firstOrNull { it.isBoundTo(hit.file) }
        if (already != null) {
            select(already)
            already.editor.reveal(hit.line, hit.column)
            return
        }
        // Opening is asynchronous: the reveal waits for the tab the read creates.
        loadScript(hit.file) { opened ->
            if (opened == null || tabSet.indexOf(opened) < 0) return@loadScript
            select(opened)
            opened.editor.reveal(hit.line, hit.column)
        }
    }

    /** `Ctrl+G` accepts `42` or `42:5`; a line that does not exist is reported, not clamped. */
    fun goToLine() {
        // Decision v5-04: the console has no line numbers to go to, and folding makes "line N"
        // ambiguous there; jumping the editor behind it would answer a question nobody asked.
        if (consoleHasFocus()) {
            statusLabel.text = labels["panel.consoleNoLines"]
            return
        }
        val input = linePrompt("") ?: return
        val (lineText, columnText) = input.trim().split(":", limit = 2).let { it[0] to it.getOrNull(1) }
        val line = lineText.trim().toIntOrNull()
        val column = columnText?.trim()?.toIntOrNull()
        if (line == null || (columnText != null && column == null)) {
            reportNotice(labels["panel.lineInputHint"])
            return
        }
        val editor = currentTab().editor
        if (!editor.goToLine(line, column)) {
            reportNotice(labels.format("panel.noSuchLine", line, editor.lineCount()))
        }
    }

    internal var linePrompt: (String) -> String? = { initial ->
        JOptionPane.showInputDialog(this, labels["panel.lineDialogTitle"], initial)
    }

    // ---- font size (ADR-0043) ----------------------------------------------

    /**
     * One step of zoom, from the wheel or the View menu. The size lives in [textSize] and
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
        statusLabel.text = labels.format("panel.fontSizeStatus", size)
    }

    /** Test seam: what the console is actually drawn at. */
    internal fun consoleFontSize(): Int = console.fontSize()

    /** Test seam: the family the console and the shell input are actually drawn in. */
    internal fun consoleFontFamily(): String = console.fontFamily()

    internal fun replFontFamily(): String = replInput.fontFamily()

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
        eachTab { it.setLineNumbersVisible(visible) }
        lineNumbersItem?.isSelected = visible
        statusLabel.text = labels[if (visible) "panel.lineNumbersShown" else "panel.lineNumbersHidden"]
    }

    /** Test seam: the column state of the tab in front. */
    internal fun lineNumbersVisible(): Boolean = currentTab().editor.lineNumbersVisible()

    /**
     * Ticket 02: the block-context strip. Same door as the line numbers: write the preference,
     * then apply to every tab, because it is a window preference.
     */
    fun setCodeContext(visible: Boolean) {
        editorPreferences.codeContext = visible
        eachTab { it.setCodeContextVisible(visible) }
        codeContextItem?.isSelected = visible
        statusLabel.text = labels[if (visible) "panel.codeContextShown" else "panel.codeContextHidden"]
    }

    internal fun codeContextVisible(): Boolean = currentTab().editor.codeContextVisible()

    private var codeContextItem: JCheckBoxMenuItem? = null

    /**
     * Applies a window-level preference to every tab — background ones included, because it
     * describes the window rather than the document that happens to be in front. A tab opened
     * later is built from the same preference, so there is nothing to replay onto it.
     */
    private fun eachTab(change: (ScriptEditor) -> Unit) {
        tabSet.all().forEach { change(it.editor) }
    }

    /** A view switch's menu box: built ticked from the stored preference, wired to its door. */
    private fun viewCheckBox(label: String, initial: Boolean, onToggle: (Boolean) -> Unit): JCheckBoxMenuItem =
        JCheckBoxMenuItem(label, initial).apply { addActionListener { onToggle(isSelected) } }

    private fun codeContextMenuItem(): JCheckBoxMenuItem =
        viewCheckBox(labels["mainMenu.codeContext"], editorPreferences.codeContext, ::setCodeContext).also { codeContextItem = it }

    private fun lineNumbersMenuItem(): JCheckBoxMenuItem =
        viewCheckBox(labels["mainMenu.lineNumbers"], editorPreferences.lineNumbers, ::setLineNumbers).also { lineNumbersItem = it }

    /**
     * Ticket 05: full height, same width, same x — IDLE's Alt+2.
     *
     * The rectangle to come back to is held in memory only: this is a view state of the current
     * session, and a restart should give the window the size the window manager hands out, not
     * the one from two days ago.
     */
    val zoomHeightAction: Action = action(
        labels["mainMenu.zoomHeight"],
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

    /** What the dialog opens with: the five values as they are right now. */
    internal fun editorSettings(): EditorSettings = EditorSettings(
        fontSize = textSize.size,
        fontFamily = textFace.family,
        indentWidth = editorPreferences.indentWidth,
        lineNumbers = editorPreferences.lineNumbers,
        trimOnSave = editorPreferences.trimOnSave,
        language = languagePreference.choice
    )

    /**
     * Where the answer comes from. The dialog is not constructed here for the same reason the
     * Find in Files window is not: a test and `--acceptance` have no display, and what has to
     * stay testable is what the panel does with an answer — including the answer "nothing",
     * which is what a cancel is.
     */
    internal var editSettings: (EditorSettings) -> EditorSettings? = { current ->
        SettingsDialog.show(SwingUtilities.getWindowAncestor(this), current, labels)
    }

    val settingsAction: Action = action(
        labels["action.settings"],
        KeyStroke.getKeyStroke(KeyEvent.VK_COMMA, menuShortcut)
    ) { openSettings() }

    fun openSettings() {
        val answer = editSettings(editorSettings()) ?: return
        applySettings(answer)
    }

    /**
     * Writes all five through the doors that already exist, so the menu checkboxes and the
     * keyboard shortcuts show the change at once. One store, no second truth (ticket 06).
     */
    fun applySettings(settings: EditorSettings) {
        val languageChanged = languagePreference.choice != settings.language
        languagePreference.choice = settings.language
        textSize.set(settings.fontSize)
        textFace.set(settings.fontFamily)
        setIndentWidth(settings.indentWidth)
        setLineNumbers(settings.lineNumbers)
        trimOnSave = settings.trimOnSave
        // Last, so the four calls above cannot race for the same label and leave whichever
        // ran last on screen as if it were the only thing that changed.
        statusLabel.text = if (languageChanged) {
            labels["settings.languageSavedRestart"]
        } else {
            labels["settings.saved"]
        }
    }

    /**
     * The one door for the indent width (ADR-0045). A window preference like the line numbers:
     * every tab changes, background ones included, and a tab opened afterwards is built with
     * it. Existing code is not re-indented — that is a formatting command, and this is not.
     */
    fun setIndentWidth(width: Int) {
        val style = IndentStyle.of(width)
        editorPreferences.indentWidth = style.width
        eachTab { it.setIndentWidth(style.width) }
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

    /**
     * Runs the blocking [Printer.print] off the event thread (ADR-0061). A driver that takes
     * seconds to start would otherwise freeze the window; tests replace this with an inline
     * runner so their assertions stay synchronous.
     */
    internal var printRunner: ((() -> Unit) -> Unit) = { task ->
        Thread(task, "kts-print").apply {
            isDaemon = true
            start()
        }
    }

    val printAction: Action = action(
        labels["action.print"],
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
            title = tab.file?.name ?: labels["print.untitled"],
            font = tab.editor.textFont(),
            tabWidth = editorPreferences.indentWidth,
            labels = labels
        )
        val job = try {
            printer()
        } catch (failure: Exception) {
            reportPrintFailure(failure)
            return
        }
        try {
            if (!job.confirm()) return
        } catch (failure: Exception) {
            reportPrintFailure(failure)
            return
        }
        printRunner {
            val failure = try {
                job.print(document)
                null
            } catch (problem: Exception) {
                problem
            }
            runOnEdt {
                if (failure != null) reportPrintFailure(failure) else statusLabel.text = labels["panel.printSent"]
            }
        }
    }

    /** ADR-0041: the user gets the reason in one sentence, `app.log` keeps the detail. */
    private fun reportPrintFailure(failure: Exception) {
        val reason = failure.message?.takeIf { it.isNotBlank() } ?: failure::class.java.simpleName
        Log.write("[print] ${failure.javaClass.name}: $reason")
        reportError(labels.format("panel.printFailed", reason))
    }

    /**
     * The text component outside the editor that holds the keyboard, when it is one of the
     * secondary inputs (shell line, find fields, console output). Edit-menu verbs must act on
     * what the user is looking at, not always on the script behind it (ADR-0061/ADR-0063).
     */
    private fun auxiliaryText(): JTextComponent? {
        val owner = editFocusOwner() as? JTextComponent ?: return null
        val secondary = console.find.holdsKeyboard(owner) ||
            SwingUtilities.isDescendingFrom(owner, replInput) ||
            SwingUtilities.isDescendingFrom(owner, find.bar)
        return if (secondary) owner else null
    }

    private fun editUndo() {
        val target = auxiliaryText()
        when {
            target == null -> currentTab().editor.undo()
            console.find.holdsKeyboard(target) -> Unit
            target === replInput.textComponent() -> replInput.undoEdit()
        }
    }

    private fun editRedo() {
        val target = auxiliaryText()
        when {
            target == null -> currentTab().editor.redo()
            console.find.holdsKeyboard(target) -> Unit
            target === replInput.textComponent() -> replInput.redoEdit()
        }
    }

    private fun editCut() {
        val target = auxiliaryText()
        when {
            target == null -> currentTab().editor.cut()
            console.find.holdsKeyboard(target) -> Unit
            else -> target.cut()
        }
    }

    private fun editCopy() {
        val target = auxiliaryText()
        when {
            target == null -> currentTab().editor.copy()
            console.find.holdsKeyboard(target) -> {
                val text = console.menu().selectedCopyText()
                if (text.isNotEmpty()) writeClipboard(text)
            }
            else -> target.copy()
        }
    }

    private fun editPaste() {
        val target = auxiliaryText()
        when {
            target == null -> currentTab().editor.paste()
            console.find.holdsKeyboard(target) -> Unit
            else -> target.paste()
        }
    }

    private fun editSelectAll() {
        val target = auxiliaryText()
        when {
            target == null -> currentTab().editor.selectAll()
            console.find.holdsKeyboard(target) -> console.menu().selectAllOutput()
            else -> target.selectAll()
        }
    }

    private fun buildMenuBar(): JMenuBar {
        val shortcut = menuShortcut

        val fileMenu = JMenu(labels["mainMenu.file"]).apply {
            add(item(newTabAction))
            add(item(closeTabAction))
            addSeparator()
            add(item(openAction))
            add(item(saveAction))
            add(item(saveAsAction))
            add(item(saveCopyAction))
            addSeparator()
            add(reopenMenu)
            add(convertToUtf8Item)
            addSeparator()
            add(item(printAction))
            addSeparator()
            add(recentMenu)
            addSeparator()
            add(item(quitAction))
        }
        // ADR-0055: the two encoding entries depend on the tab on screen, and this is the only
        // moment anyone can see them.
        fileMenu.addMenuListener(object : MenuListener {
            override fun menuSelected(event: MenuEvent) = refreshEncodingMenu()
            override fun menuDeselected(event: MenuEvent) = Unit
            override fun menuCanceled(event: MenuEvent) = Unit
        })

        val editMenu = JMenu(labels["mainMenu.edit"]).apply {
            add(item(action(labels["mainMenu.undo"], KeyStroke.getKeyStroke(KeyEvent.VK_Z, shortcut)) { editUndo() }))
            add(item(action(labels["mainMenu.redo"], KeyStroke.getKeyStroke(KeyEvent.VK_Y, shortcut)) { editRedo() }))
            addSeparator()
            add(item(action(labels["mainMenu.cut"], KeyStroke.getKeyStroke(KeyEvent.VK_X, shortcut)) { editCut() }))
            add(item(action(labels["mainMenu.copy"], KeyStroke.getKeyStroke(KeyEvent.VK_C, shortcut)) { editCopy() }))
            add(item(action(labels["mainMenu.paste"], KeyStroke.getKeyStroke(KeyEvent.VK_V, shortcut)) { editPaste() }))
            add(
                item(
                    action(labels["mainMenu.selectAll"], KeyStroke.getKeyStroke(KeyEvent.VK_A, shortcut)) {
                        editSelectAll()
                    }
                )
            )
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

        val formatMenu = JMenu(labels["mainMenu.format"]).apply {
            add(item(commentAction))
            add(item(indentAction))
            add(item(outdentAction))
            add(item(rstripAction))
            addSeparator()
            add(JCheckBoxMenuItem(labels["mainMenu.trimOnSave"], trimOnSave).apply {
                addActionListener { trimOnSave = isSelected }
                trimOnSaveItem = this
            })
        }

        // Ticket 04: the "how it looks" switches live together instead of being mixed into
        // 格式, which is about changing the text. IDLE keeps the same split in Options.
        val viewMenu = JMenu(labels["mainMenu.view"]).apply {
            add(lineNumbersMenuItem())
            add(codeContextMenuItem())
            add(zoomHeightItem())
            addSeparator()
            add(item(zoomInAction))
            add(item(zoomOutAction))
            add(item(resetZoomAction))
            addSeparator()
            add(item(settingsAction))
        }

        val runMenu = JMenu(labels["mainMenu.run"]).apply {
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

        val helpMenu = JMenu(labels["mainMenu.help"]).apply {
            add(item(action(labels["action.usage"], null) { openHelp() }))
            add(item(action(labels["action.shortcuts"], KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0)) { openShortcuts() }))
            add(item(action(labels["action.kotlinDocs"], null) { openKotlinDocs() }))
            add(item(contextHelpAction))
            addSeparator()
            add(item(action(labels["action.about"], null) { openAbout() }))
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

    private fun item(action: Action) = JMenuItem(action)

    /**
     * ADR-0055: both encoding entries need a file on disk, and 转存 has nothing to do once the
     * tab is already UTF-8. Recomputed whenever 文件 opens — the only moment either is visible
     * — so no other code path has to remember to call it.
     */
    internal fun refreshEncodingMenu() {
        val tab = currentTab()
        val bound = tab.file != null
        reopenMenu.isEnabled = bound
        for (index in 0 until reopenMenu.itemCount) {
            reopenMenu.getItem(index).isEnabled = bound
        }
        convertToUtf8Item.isEnabled = bound && tab.encoding != ScriptEncoding.UTF8
    }

    /**
     * The look every status-bar label shares: small, grey, with room to breathe.
     *
     * One factory rather than three copies of the same four lines. [left] is the only thing
     * that differs — the session label sits flush against the status label's text, so it
     * carries no left padding of its own.
     */
    private fun chromeLabel(text: String, left: Int = 10): JLabel = JLabel(text).apply {
        font = font.deriveFont(Font.PLAIN, 12f)
        foreground = Palette.MUTED
        border = BorderFactory.createEmptyBorder(4, left, 4, 10)
    }

    /**
     * Tab switching used to reach the keyboard through a `标签` menu, whose accelerators did
     * the binding (ADR-0031). With the menu gone the keys have to be bound directly, or
     * removing a menu that only restates the tab strip would also remove the shortcuts.
     */
    private fun installWindowShortcuts() {
        val ctrl = KeyEvent.CTRL_DOWN_MASK
        bindWindowKey(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, ctrl), "ktsidle.nextTab") { tabSet.cycle(1) }
        bindWindowKey(
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, ctrl or KeyEvent.SHIFT_DOWN_MASK),
            "ktsidle.previousTab"
        ) { tabSet.cycle(-1) }
        for (slot in 1..9) {
            bindWindowKey(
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
            SessionState.NotStarted -> labels["panel.ready"]
            // The one wait with no output to watch. Naming the work and its usual cost is
            // the difference between "frozen" and "starting"; the bar says it is still going.
            SessionState.Starting -> labels["panel.starting"]
            SessionState.Ready -> labels["panel.ready"]
            SessionState.Busy -> labels["panel.running"]
            SessionState.Restarting -> labels["panel.restarting"]
            is SessionState.Unavailable -> labels.format("panel.unavailable", state.reason)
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

        /**
         * The characters IDLE puts in front of its recent entries (`editor.py`'s `ulchars`).
         * Not a decimal counter: the 10th entry is `0` and the 11th is `A`. Twenty-one of them,
         * which is also where `RecentFiles.DEFAULT_LIMIT` comes from (tickets v5-09, v5-10).
         */
        const val RECENT_POSITIONS = "1234567890ABCDEFGHIJK"

        fun defaultRunExecutor(): Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "kts-run").apply { isDaemon = true }
        }
    }
}
