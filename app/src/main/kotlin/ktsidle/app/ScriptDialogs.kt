package ktsidle.app

import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.filechooser.FileNameExtensionFilter

/** File chooser dialogs for `.kts` scripts, kept apart from the panel's state machine. */
internal object ScriptDialogs {

    fun chooseScriptToOpen(parent: Component): File? {
        val chooser = chooser("打开脚本")
        return if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    fun chooseScriptToSave(parent: Component, current: File?): File? {
        val chooser = chooser("另存为").apply {
            selectedFile = current ?: File("script.kts")
        }
        return if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
    }

    /**
     * Asks for the argument line (ticket 08). Returns the raw text, or null when cancelled.
     *
     * One text field plus a live count underneath: the count is the only feedback that
     * `"a b" c` is two arguments, and it answers the question before the run, not after.
     */
    fun askRunArguments(parent: Component, initial: String): String? {
        val field = JTextField(initial, 32)
        val count = JLabel("").apply {
            font = font.deriveFont(Font.PLAIN, 11f)
        }

        fun update() {
            val parsed = Arguments.parse(field.text)
            count.text = when (parsed.size) {
                0 -> "将发出 0 个参数"
                else -> "将发出 ${parsed.size} 个参数：" + parsed.joinToString(" | ") { "'$it'" }
            }
        }
        update()
        field.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = update()
            override fun removeUpdate(e: DocumentEvent) = update()
            override fun changedUpdate(e: DocumentEvent) = update()
        })

        val content = JPanel(BorderLayout(0, 6)).apply {
            preferredSize = Dimension(420, 62)
            add(field, BorderLayout.NORTH)
            add(count, BorderLayout.CENTER)
        }

        val choice = JOptionPane.showConfirmDialog(
            parent,
            content,
            "运行参数（按空白分隔，引号可保护空格）",
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE
        )
        return if (choice == JOptionPane.OK_OPTION) field.text else null
    }

    private fun chooser(title: String) = JFileChooser().apply {
        dialogTitle = title
        fileFilter = FileNameExtensionFilter("Kotlin 脚本 (*.kts)", ScriptFiles.EXTENSION)
    }
}
