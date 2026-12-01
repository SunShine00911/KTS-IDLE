package ktsidle.app

import ktsidle.app.editor.ScriptEditor
import ktsidle.core.KtsSession
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.BorderFactory
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JLabel
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JSplitPane
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.filechooser.FileNameExtensionFilter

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
    private val controller = RunController(session, console, executor) { running ->
        ConsoleView.onEdt { setRunning(running) }
    }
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
    private var dirty = false

    /** Notified whenever the window title would change. */
    var onTitleChanged: (String) -> Unit = {}

    val runAction: Action = action("运行脚本", KeyEvent.VK_F5, 0) { runCurrentScript() }
    val clearOutputAction: Action = action("清空控制台", 0, 0) { controller.clearOutput() }

    val menuBar: JMenuBar = buildMenuBar()

    init {
        editor.onModified = {
            if (!dirty) {
                dirty = true
                notifyTitle()
            }
        }

        val split = JSplitPane(JSplitPane.HORIZONTAL_SPLIT, editor, console).apply {
            resizeWeight = 0.62
            dividerSize = 6
            border = BorderFactory.createEmptyBorder()
        }

        add(split, BorderLayout.CENTER)
        add(statusBar, BorderLayout.SOUTH)
        minimumSize = Dimension(640, 420)
    }

    // ---- document state -----------------------------------------------------

    fun scriptText(): String = editor.text()

    fun setScriptText(source: String) = editor.setText(source)

    fun documentTitle(): String = ScriptFiles.title(currentFile, dirty)

    fun consoleText(): String = console.text()

    fun newScript() {
        editor.setText("")
        currentFile = null
        dirty = false
        notifyTitle()
        editor.focus()
    }

    fun loadScript(file: File) {
        editor.setText(ScriptFiles.read(file))
        currentFile = file
        dirty = false
        notifyTitle()
        editor.focus()
    }

    /** Saves to the current file, asking for a name when there is none yet. */
    fun saveScript(): Boolean {
        val file = currentFile ?: return saveScriptAs()
        ScriptFiles.write(file, scriptText())
        dirty = false
        notifyTitle()
        statusLabel.text = "已保存 ${file.name}"
        return true
    }

    fun saveScriptTo(file: File) {
        val target = ScriptFiles.withKtsExtension(file)
        ScriptFiles.write(target, scriptText())
        currentFile = target
        dirty = false
        notifyTitle()
        statusLabel.text = "已保存 ${target.name}"
    }

    fun runCurrentScript() = controller.run(scriptText())

    /** Returns false when the user decides to stay (cancel, or a cancelled save dialog). */
    fun confirmDiscard(): Boolean {
        if (!dirty) return true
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

    // ---- actions ------------------------------------------------------------

    private fun buildMenuBar(): JMenuBar {
        val shortcut = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx

        val fileMenu = JMenu("文件").apply {
            add(item(action("新建", KeyEvent.VK_N, shortcut) { if (confirmDiscard()) newScript() }))
            add(item(action("打开…", KeyEvent.VK_O, shortcut) { if (confirmDiscard()) chooseAndOpen() }))
            add(item(action("保存", KeyEvent.VK_S, shortcut) { saveScript() }))
            add(item(action("另存为…", KeyEvent.VK_S, shortcut or KeyEvent.SHIFT_DOWN_MASK) { saveScriptAs() }))
            addSeparator()
            add(item(action("退出", KeyEvent.VK_Q, shortcut) { requestCloseThroughWindow() }))
        }

        val editMenu = JMenu("编辑").apply {
            add(item(action("撤销", KeyEvent.VK_Z, shortcut) { editor.undo() }))
            add(item(action("重做", KeyEvent.VK_Y, shortcut) { editor.redo() }))
            addSeparator()
            add(item(action("剪切", KeyEvent.VK_X, shortcut) { editor.cut() }))
            add(item(action("复制", KeyEvent.VK_C, shortcut) { editor.copy() }))
            add(item(action("粘贴", KeyEvent.VK_V, shortcut) { editor.paste() }))
            add(item(action("全选", KeyEvent.VK_A, shortcut) { editor.selectAll() }))
        }

        val runMenu = JMenu("运行").apply {
            add(item(runAction))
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

    private fun action(
        name: String,
        keyCode: Int,
        modifiers: Int,
        body: () -> Unit
    ): Action = object : AbstractAction(name) {
        init {
            if (keyCode != 0) {
                putValue(ACCELERATOR_KEY, KeyStroke.getKeyStroke(keyCode, modifiers))
            }
        }

        override fun actionPerformed(e: ActionEvent) = body()
    }

    private fun chooseAndOpen() {
        val chooser = scriptChooser("打开脚本")
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            loadScript(chooser.selectedFile)
        }
    }

    private fun saveScriptAs(): Boolean {
        val chooser = scriptChooser("另存为").apply {
            selectedFile = currentFile ?: File("script.kts")
        }
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return false
        saveScriptTo(chooser.selectedFile)
        return true
    }

    private fun scriptChooser(title: String) = JFileChooser().apply {
        dialogTitle = title
        fileFilter = FileNameExtensionFilter("Kotlin 脚本 (*.kts)", ScriptFiles.EXTENSION)
    }

    private fun requestCloseThroughWindow() {
        val window = SwingUtilities.getWindowAncestor(this) as? JFrame ?: return
        window.dispatchEvent(java.awt.event.WindowEvent(window, java.awt.event.WindowEvent.WINDOW_CLOSING))
    }

    private fun setRunning(running: Boolean) {
        runAction.isEnabled = !running
        statusLabel.text = if (running) "运行中…" else "就绪"
    }

    private fun notifyTitle() = onTitleChanged(documentTitle())

    private companion object {
        fun defaultRunExecutor(): Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "kts-run").apply { isDaemon = true }
        }
    }
}
