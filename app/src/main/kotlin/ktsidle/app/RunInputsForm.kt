package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * The two fields of 「运行参数与标准输入」(tickets 08/31), built without a window (v13-03).
 *
 * Split from the dialog for the same reason as [SettingsForm]: the part that can be wrong
 * quietly — does the count follow the typed argument line, do the fields have accessible
 * names and point back at their labels — is testable headless, while a modal `JOptionPane`
 * needs a display.
 *
 * The argument field keeps its live count: the count is the only feedback that `"a b" c`
 * is two arguments, and it answers the question before the run, not after. The input area
 * is multi-line because newlines are meaningful there, and the hint says what an empty box
 * means, because "reads nothing and ends" is not obvious from an empty box.
 */
internal class RunInputsForm(
    initialArguments: String,
    initialStdin: String,
    private val labels: AppText = UiText.current
) : JPanel(BorderLayout(0, 6)) {

    private val argumentField = JTextField(initialArguments, 32).apply {
        accessibleContext.accessibleName = labels["runinputs.arguments"]
    }

    private val argumentCount = JLabel("").apply {
        font = font.deriveFont(Font.PLAIN, 11f)
    }

    private val stdinArea = JTextArea(initialStdin, 7, 32).apply {
        lineWrap = true
        wrapStyleWord = true
        font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        accessibleContext.accessibleName = labels["runinputs.stdin"]
    }

    private val stdinLabel = JLabel(labels["runinputs.stdinHint"]).apply {
        font = font.deriveFont(Font.PLAIN, 11f)
        labelFor = stdinArea
    }

    init {
        preferredSize = Dimension(460, 250)
        argumentField.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = updateCount()
            override fun removeUpdate(e: DocumentEvent) = updateCount()
            override fun changedUpdate(e: DocumentEvent) = updateCount()
        })
        updateCount()
        val argumentRow = JPanel(BorderLayout(6, 0)).apply {
            add(JLabel(labels["runinputs.arguments"]).apply { labelFor = argumentField }, BorderLayout.WEST)
            add(argumentField, BorderLayout.CENTER)
        }
        val arguments = JPanel(BorderLayout(0, 4)).apply {
            add(argumentRow, BorderLayout.NORTH)
            add(argumentCount, BorderLayout.CENTER)
        }
        add(arguments, BorderLayout.NORTH)
        add(JScrollPane(stdinArea), BorderLayout.CENTER)
        add(stdinLabel, BorderLayout.SOUTH)
    }

    fun arguments(): String = argumentField.text

    fun standardInput(): String = stdinArea.text

    /** Test seam: the argument field, so typing through it updates the count like a keystroke. */
    internal fun argumentFieldView(): JTextField = argumentField

    internal fun argumentCountText(): String = argumentCount.text

    private fun updateCount() {
        val parsed = Arguments.parse(argumentField.text)
        argumentCount.text = when (parsed.size) {
            0 -> labels["runinputs.countZero"]
            else -> labels.format("runinputs.countPrefix", parsed.size, parsed.joinToString(" | ") { "'$it'" })
        }
    }
}
