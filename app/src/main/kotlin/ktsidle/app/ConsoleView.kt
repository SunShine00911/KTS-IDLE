package ktsidle.app

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextPane
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument

/**
 * The console pane: a read-only text stream fed by [ConsoleSink], with the REPL input
 * attached at the bottom (ADR-0019). Colours distinguish output, errors, the echo of
 * what the user typed, and status notices.
 */
class ConsoleView : JPanel(BorderLayout()), ConsoleSink {

    private val textPane = JTextPane().apply {
        isEditable = false
        font = Font(Font.MONOSPACED, Font.PLAIN, 13)
        background = Color(0xFBFBFB)
        border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
    }

    private val outputStyle = style(Color(0x1F1F1F))
    private val errorStyle = style(Color(0xB3261E))
    private val diagnosticStyle = style(Color(0xB3261E))
    private val inputStyle = style(Color(0x1565C0))
    private val noticeStyle = style(Color(0x6B6B6B))
    private val scrollPane = JScrollPane(textPane)

    init {
        add(
            JLabel("控制台").apply {
                font = font.deriveFont(Font.PLAIN, 12f)
                foreground = Color(0x6B6B6B)
                border = BorderFactory.createEmptyBorder(4, 8, 4, 0)
            },
            BorderLayout.NORTH
        )
        add(scrollPane, BorderLayout.CENTER)
    }

    override fun appendOutput(text: String) = append(text, outputStyle)

    override fun appendError(text: String) = append(text, errorStyle)

    override fun appendDiagnostic(text: String) = append(text, diagnosticStyle)

    override fun appendInput(text: String) = append(text, inputStyle)

    override fun appendNotice(text: String) = append(text, noticeStyle)

    /** Puts the REPL input line at the foot of the console. */
    fun attachInput(input: java.awt.Component) = add(input, BorderLayout.SOUTH)

    override fun clear() = runOnEdt {
        textPane.document.remove(0, textPane.document.length)
    }

    /** Snapshot of everything shown so far. */
    fun text(): String = textPane.document.getText(0, textPane.document.length)

    private fun append(text: String, style: SimpleAttributeSet) {
        if (text.isEmpty()) return
        runOnEdt {
            val document: StyledDocument = textPane.styledDocument
            document.insertString(document.length, text, style)
            textPane.caretPosition = document.length
        }
    }

    private fun style(color: Color) = SimpleAttributeSet().apply {
        StyleConstants.setForeground(this, color)
    }
}
