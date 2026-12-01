package ktsidle.app.repl

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.KeyStroke

/**
 * The `>>>` line at the foot of the console (ADR-0019): Enter submits, ↑/↓ walk the
 * submission history. The console text itself stays read-only.
 */
class ReplInput : JPanel(BorderLayout()) {

    /** Called with the trimmed submission; exceptions are the controller's business. */
    var onSubmit: (String) -> Unit = {}

    private val prompt = JLabel(">>>").apply {
        font = Font(Font.MONOSPACED, Font.BOLD, 13)
        foreground = Color(0x1565C0)
        border = BorderFactory.createEmptyBorder(0, 10, 0, 6)
    }

    private val field = JTextField().apply {
        font = Font(Font.MONOSPACED, Font.PLAIN, 13)
        border = BorderFactory.createEmptyBorder(6, 0, 6, 8)
    }

    private val history = SubmissionHistory()

    init {
        isOpaque = true
        background = Color(0xFBFBFB)
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, Color(0xE0E0E0))
        add(prompt, BorderLayout.WEST)
        add(field, BorderLayout.CENTER)

        field.addActionListener { submit() }

        bind(field, KeyEvent.VK_UP, "ktsidle.history-up") { historyUp() }
        bind(field, KeyEvent.VK_DOWN, "ktsidle.history-down") { historyDown() }
    }

    fun submit(line: String = field.text) {
        if (!field.isEnabled) return
        val command = line.trim()
        if (command.isEmpty()) return
        history.record(command)
        field.text = ""
        onSubmit(command)
    }

    fun setInput(text: String) {
        field.text = text
        field.caretPosition = text.length
    }

    fun inputText(): String = field.text

    fun setInputEnabled(enabled: Boolean) {
        field.isEnabled = enabled
        field.background = if (enabled) Color.WHITE else Color(0xF2F2F2)
    }

    fun focusInput() = field.requestFocusInWindow()

    /** Test seam: goes through the same action listener a real Enter key would. */
    internal fun pressEnter() = field.postActionEvent()

    internal fun historyUp() {
        history.previous(field.text)?.let(::setInput)
    }

    internal fun historyDown() {
        history.next()?.let(::setInput)
    }

    private fun bind(target: JTextField, keyCode: Int, name: String, body: () -> Unit) {
        target.inputMap.put(KeyStroke.getKeyStroke(keyCode, 0), name)
        target.actionMap.put(name, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = body()
        })
    }
}
