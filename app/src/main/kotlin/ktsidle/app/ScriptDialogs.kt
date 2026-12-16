package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.awt.Component
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter

/** File chooser dialogs for `.kts` scripts, kept apart from the panel's state machine. */
internal object ScriptDialogs {

    fun chooseScriptToOpen(parent: Component, directories: DialogDirectories, text: AppText = UiText.current): File? {
        val chooser = chooser(text["script.openTitle"], directories, current = null, text = text)
        val chosen = if (chooser.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        chosen?.let(directories::remember)
        return chosen
    }

    fun chooseScriptToSave(
        parent: Component,
        current: File?,
        directories: DialogDirectories,
        text: AppText = UiText.current
    ): File? {
        val chooser = chooser(text["script.saveAsTitle"], directories, current, text = text)
        val chosen = if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        chosen?.let(directories::remember)
        return chosen
    }

    /** Where the console's own text goes (ticket v4-04); a text file, not a script. */
    fun chooseConsoleSave(
        parent: Component,
        current: File?,
        directories: DialogDirectories,
        text: AppText = UiText.current
    ): File? {
        val chooser = chooser(
            text["script.saveConsoleTitle"],
            directories,
            current,
            suggestedName = "console.txt",
            filter = FileNameExtensionFilter(text["script.textFilter"], "txt"),
            text = text
        )
        val chosen = if (chooser.showSaveDialog(parent) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
        chosen?.let(directories::remember)
        return chosen
    }

    /**
     * Asks for the argument line **and** the standard input (ticket 08, ticket 31).
     * Returns null when cancelled — "not this time" is not an edit to the document.
     *
     * The fields and their live count live in [RunInputsForm] so the part that can be
     * checked headless stays apart from the modal box (v13-03).
     */
    fun askRunInputs(
        parent: Component,
        initialArguments: String,
        initialStdin: String,
        text: AppText = UiText.current
    ): RunInputs? {
        val form = RunInputsForm(initialArguments, initialStdin, text)
        val choice = JOptionPane.showConfirmDialog(
            parent,
            form,
            text["runinputs.title"],
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE
        )
        return if (choice == JOptionPane.OK_OPTION) RunInputs(form.arguments(), form.standardInput()) else null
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
        filter: FileNameExtensionFilter? = null,
        text: AppText = UiText.current
    ): JFileChooser = JFileChooser().apply {
        dialogTitle = title
        fileFilter = filter ?: FileNameExtensionFilter(text["script.ktsFilter"], ScriptFiles.EXTENSION)
        directories.start(current)?.let { start ->
            currentDirectory = start
            // A save dialog that starts in the right folder still needs a *name* to
            // preselect; keeping the document's own name is what makes "save as a variant"
            // one keystroke away.
            selectedFile = File(start, current?.name ?: suggestedName)
        }
    }

    /** A save dialog with nothing to suggest still needs a plausible file name. */
    private const val DEFAULT_NAME = "script.kts"
}
