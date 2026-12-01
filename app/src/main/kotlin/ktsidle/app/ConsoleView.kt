package ktsidle.app

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument

/**
 * The console pane. In v1 it is read-only output; ticket 05 adds the REPL input
 * line below it and reuses the same text stream (ADR-0015).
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

    override fun clear() = onEdt {
        textPane.document.remove(0, textPane.document.length)
    }

    /** Snapshot of everything shown so far; used by tests and by ticket 05. */
    fun text(): String = textPane.document.getText(0, textPane.document.length)

    private fun append(text: String, style: SimpleAttributeSet) {
        if (text.isEmpty()) return
        onEdt {
            val document: StyledDocument = textPane.styledDocument
            document.insertString(document.length, text, style)
            textPane.caretPosition = document.length
        }
    }

    private fun style(color: Color) = SimpleAttributeSet().apply {
        StyleConstants.setForeground(this, color)
    }

    internal companion object {
        /**
         * Apply immediately on the EDT; otherwise queue. Run results arrive from the
         * execution thread, so this is the single place that crosses back to Swing.
         */
        fun onEdt(block: () -> Unit) {
            if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
        }
    }
}
