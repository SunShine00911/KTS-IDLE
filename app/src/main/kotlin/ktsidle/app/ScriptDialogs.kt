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
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.filechooser.FileNameExtensionFilter

/** File chooser dialogs for `.kts` scripts, kept apart from the panel's state machine. */
internal object ScriptDialogs {

    fun chooseScriptToOpen(parent: Component, directories: DialogDirectories): File? {
        val chooser = chooser("打开脚本", directories, current = null)
        val chosen = if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        chosen?.let(directories::remember)
        return chosen
    }

    fun chooseScriptToSave(parent: Component, current: File?, directories: DialogDirectories): File? {
        val chooser = chooser("另存为", directories, current)
        val chosen = if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        chosen?.let(directories::remember)
        return chosen
    }

    /** Where the console's own text goes (ticket v4-04); a text file, not a script. */
    fun chooseConsoleSave(parent: Component, current: File?, directories: DialogDirectories): File? {
        val chooser = chooser(
            "另存控制台内容",
            directories,
            current,
            suggestedName = "console.txt",
            filter = FileNameExtensionFilter("文本文件 (*.txt)", "txt")
        )
        val chosen = if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        chosen?.let(directories::remember)
        return chosen
    }

    /**
     * Asks for the argument line **and** the standard input (ticket 08, ticket 31).
     * Returns null when cancelled — "not this time" is not an edit to the document.
     *
     * The argument field keeps its live count: the count is the only feedback that `"a b" c`
     * is two arguments, and it answers the question before the run, not after. The input
     * area is multi-line because newlines are meaningful there, and it says what an empty
     * box means, because "reads nothing and ends" is not obvious from an empty box.
     */
    fun askRunInputs(parent: Component, initialArguments: String, initialStdin: String): RunInputs? {
        val field = JTextField(initialArguments, 32)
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

        val stdinArea = JTextArea(initialStdin, 7, 32).apply {
            lineWrap = true
            wrapStyleWord = true
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        }
        val stdinHint = JLabel("标准输入：脚本的 System.in，按原样送去；留空则脚本立即读到文件结束").apply {
            font = font.deriveFont(Font.PLAIN, 11f)
        }
        val arguments = JPanel(BorderLayout(0, 4)).apply {
            add(field, BorderLayout.NORTH)
            add(count, BorderLayout.CENTER)
        }
        val content = JPanel(BorderLayout(0, 6)).apply {
            preferredSize = Dimension(460, 250)
            add(arguments, BorderLayout.NORTH)
            add(JScrollPane(stdinArea), BorderLayout.CENTER)
            add(stdinHint, BorderLayout.SOUTH)
        }

        val choice = JOptionPane.showConfirmDialog(
            parent,
            content,
            "运行参数与标准输入",
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE
        )
        return if (choice == JOptionPane.OK_OPTION) RunInputs(field.text, stdinArea.text) else null
    }

    /** What the dialog collected: the raw argument line and the raw standard input. */
    data class RunInputs(val arguments: String, val stdin: String)

    /**
     * The starting directory comes from [directories] (ticket v4-06), not from the chooser's
     * own default: `new JFileChooser()` starts in the last place the *JVM* used, which after
     * a launcher-driven start is not a place the user has ever been.
     */
    private fun chooser(
        title: String,
        directories: DialogDirectories,
        current: File?,
        suggestedName: String = DEFAULT_NAME,
        filter: FileNameExtensionFilter = KTS_FILTER
    ): JFileChooser = JFileChooser().apply {
        dialogTitle = title
        fileFilter = filter
        directories.start(current)?.let { start ->
            currentDirectory = start
            // A save dialog that starts in the right folder still needs a *name* to
            // preselect; keeping the document's own name is what makes "save as a variant"
            // one keystroke away.
            selectedFile = File(start, current?.name ?: suggestedName)
        }
    }

    private val KTS_FILTER = FileNameExtensionFilter("Kotlin 脚本 (*.kts)", ScriptFiles.EXTENSION)

    /** A save dialog with nothing to suggest still needs a plausible file name. */
    private const val DEFAULT_NAME = "script.kts"
}
