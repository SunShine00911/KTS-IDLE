package ktsidle.app

import ktsidle.app.editor.ScriptEditor
import ktsidle.app.repl.ReplInput
import ktsidle.core.KtsSession
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.KeyboardFocusManager
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JSplitPane
import javax.swing.JToolBar
import javax.swing.KeyStroke
import javax.swing.SwingUtilities

/**
 * Main window content for v1: script editor on the left, console on the right,
 * status bar at the bottom (ADR-0015). All execution goes through [KtsSession].
 */
class KtsIdlePanel(
    private val session: KtsSession,
    executor: Executor = defaultRunExecutor()
) : JPanel(BorderLayout()) {

    private val editor = ScriptEditor()
    private val console = ConsoleView()
    private val controller = SessionController(session, console, executor) { running ->
        runOnEdt { setRunning(running) }
    }
    private val replInput = ReplInput().apply { onSubmit = { submitRepl(it) } }
    private val menuShortcut = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
    private val statusLabel = JLabel("就绪").apply {
        font = font.deriveFont(Font.PLAIN, 12f)
        foreground = Color(0x6B6B6B)
        border = BorderFactory.createEmptyBorder(4, 10, 4, 10)
    }
    private val statusBar = JPanel(BorderLayout()).apply {
        background = Color(0xF7F7F7)
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, Color(0xE0E0E0))
        preferredSize = Dimension(0, 26)
        add(statusLabel, BorderLayout.WEST)
    }

    private var currentFile: File? = null
    private var savedText = ""
    private var replHadFocus = false

    /** Notified whenever the window title would change. */
    var onTitleChanged: (String) -> Unit = {}

    val runAction: Action = action("运行脚本", KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0)) { runCurrentScript() }
    val resetAction: Action = action("重置会话", KeyStroke.getKeyStroke(KeyEvent.VK_R, menuShortcut)) { resetSession() }
    val sendToReplAction: Action = action(
        "发送到 REPL",
        KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, menuShortcut)
    ) { sendSelectionToRepl() }
    val clearOutputAction: Action = action("清空控制台", null) { controller.clearOutput() }

    val menuBar: JMenuBar = buildMenuBar()

    init {
        editor.onModified = { notifyTitle() }

        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, editorWithToolbar(), console).apply {
            resizeWeight = 0.62
            dividerSize = 6
            border = BorderFactory.createEmptyBorder()
        }

        console.attachInput(replInput)

        add(split, BorderLayout.CENTER)
        add(statusBar, BorderLayout.SOUTH)
        minimumSize = Dimension(640, 420)
        notifyTitle()
    }

    // ---- document state -----------------------------------------------------

    fun scriptText(): String = editor.text()

    fun setScriptText(source: String) = editor.setText(source)

    /** True while a run, evaluation or reset is still in flight (used by the bundle acceptance). */
    val isBusy: Boolean get() = controller.isBusy

    fun documentTitle(): String = ScriptFiles.title(currentFile, isDirty())

    fun consoleText(): String = console.text()

    fun newScript() {
        editor.setText("")
        savedText = ""
        currentFile = null
        notifyTitle()
        editor.focus()
    }

    fun loadScript(file: File) {
        val source = ScriptFiles.read(file)
        editor.setText(source)
        savedText = source
        currentFile = file
        notifyTitle()
        editor.focus()
    }

    /** Saves to the current file, asking for a name when there is none yet. */
    fun saveScript(): Boolean {
        val file = currentFile ?: return saveScriptAs()
        ScriptFiles.write(file, scriptText())
        savedText = scriptText()
        notifyTitle()
        statusLabel.text = "已保存 ${file.name}"
        return true
    }

    fun saveScriptTo(file: File) {
        val target = ScriptFiles.withKtsExtension(file)
        ScriptFiles.write(target, scriptText())
        currentFile = target
        savedText = scriptText()
        notifyTitle()
        statusLabel.text = "已保存 ${target.name}"
    }

    fun runCurrentScript() = controller.runScript(scriptText())

    /**
     * Sends a REPL line to the same session the editor runs in; echoes it first (ADR-0019).
     * Returns false — without eating the text — when the core is still busy.
     */
    fun submitRepl(line: String): Boolean {
        if (controller.isBusy) return false
        val command = line.trim()
        if (command.isEmpty()) return false
        console.appendInput(">>> $command\n")
        controller.evaluate(command)
        return true
    }

    /** Sends the editor's selection (or the caret's line) to the same session. */
    fun sendSelectionToRepl() {
        submitRepl(editor.selectedOrLineText())
    }

    fun resetSession() = controller.reset()

    /** Returns false when the user decides to stay (cancel, or a cancelled save dialog). */
    fun confirmDiscard(): Boolean {
        if (!isDirty()) return true
        val choice = JOptionPane.showConfirmDialog(
            this,
            "当前脚本尚未保存，是否保存？",
            "KTS IDLE",
            JOptionPane.YES_NO_CANCEL_OPTION,
            JOptionPane.QUESTION_MESSAGE
        )
        return when (choice) {
            JOptionPane.YES_OPTION -> saveScript()
            JOptionPane.NO_OPTION -> true
            else -> false
        }
    }

    fun focusEditor() = editor.focus()

    // ---- layout -------------------------------------------------------------

    private fun editorWithToolbar(): JPanel = JPanel(BorderLayout()).apply {
        add(
            JToolBar().apply {
                isFloatable = false
                border = BorderFactory.createEmptyBorder(2, 4, 2, 4)
                add(JButton(runAction).apply { isFocusable = false })
                add(JButton(sendToReplAction).apply { isFocusable = false })
                add(JButton(resetAction).apply { isFocusable = false })
            },
            BorderLayout.NORTH
        )
        add(editor, BorderLayout.CENTER)
    }

    private fun buildMenuBar(): JMenuBar {
        val shortcut = menuShortcut

        val fileMenu = JMenu("文件").apply {
            add(item(action("新建", KeyStroke.getKeyStroke(KeyEvent.VK_N, shortcut)) {
                if (confirmDiscard()) newScript()
            }))
            add(item(action("打开…", KeyStroke.getKeyStroke(KeyEvent.VK_O, shortcut)) {
                if (confirmDiscard()) ScriptDialogs.chooseScriptToOpen(this@KtsIdlePanel)?.let(::loadScript)
            }))
            add(item(action("保存", KeyStroke.getKeyStroke(KeyEvent.VK_S, shortcut)) { saveScript() }))
            add(item(action("另存为…", KeyStroke.getKeyStroke(KeyEvent.VK_S, shortcut or KeyEvent.SHIFT_DOWN_MASK)) {
                saveScriptAs()
            }))
            addSeparator()
            add(item(action("退出", KeyStroke.getKeyStroke(KeyEvent.VK_Q, shortcut)) { requestCloseThroughWindow() }))
        }

        val editMenu = JMenu("编辑").apply {
            add(item(action("撤销", KeyStroke.getKeyStroke(KeyEvent.VK_Z, shortcut)) { editor.undo() }))
            add(item(action("重做", KeyStroke.getKeyStroke(KeyEvent.VK_Y, shortcut)) { editor.redo() }))
            addSeparator()
            add(item(action("剪切", KeyStroke.getKeyStroke(KeyEvent.VK_X, shortcut)) { editor.cut() }))
            add(item(action("复制", KeyStroke.getKeyStroke(KeyEvent.VK_C, shortcut)) { editor.copy() }))
            add(item(action("粘贴", KeyStroke.getKeyStroke(KeyEvent.VK_V, shortcut)) { editor.paste() }))
            add(item(action("全选", KeyStroke.getKeyStroke(KeyEvent.VK_A, shortcut)) { editor.selectAll() }))
        }

        val runMenu = JMenu("运行").apply {
            add(item(runAction))
            add(item(sendToReplAction))
            add(item(resetAction))
            addSeparator()
            add(item(clearOutputAction))
        }

        return JMenuBar().apply {
            add(fileMenu)
            add(editMenu)
            add(runMenu)
        }
    }

    private fun item(action: Action) = JMenuItem(action)

    private fun action(name: String, accelerator: KeyStroke?, body: () -> Unit): Action =
        object : AbstractAction(name) {
            init {
                if (accelerator != null) putValue(ACCELERATOR_KEY, accelerator)
            }

            override fun actionPerformed(e: ActionEvent) = body()
        }

    private fun saveScriptAs(): Boolean {
        val target = ScriptDialogs.chooseScriptToSave(this, currentFile) ?: return false
        saveScriptTo(target)
        return true
    }

    private fun requestCloseThroughWindow() {
        val window = SwingUtilities.getWindowAncestor(this) as? JFrame ?: return
        window.dispatchEvent(java.awt.event.WindowEvent(window, java.awt.event.WindowEvent.WINDOW_CLOSING))
    }

    /** Dirty means "text differs from what is on disk", so undo back to the saved text clears it. */
    private fun isDirty(): Boolean = scriptText() != savedText

    private fun setRunning(running: Boolean) {
        if (running) replHadFocus = replInput.hasFocus()
        runAction.isEnabled = !running
        sendToReplAction.isEnabled = !running
        resetAction.isEnabled = !running
        replInput.setInputEnabled(!running)
        if (!running) restoreReplFocus()
        statusLabel.text = if (running) "运行中…" else "就绪"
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
        fun defaultRunExecutor(): Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "kts-run").apply { isDaemon = true }
        }
    }
}
