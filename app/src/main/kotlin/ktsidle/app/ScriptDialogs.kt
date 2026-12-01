package ktsidle.app

import java.awt.Component
import java.io.File
import javax.swing.JFileChooser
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

    private fun chooser(title: String) = JFileChooser().apply {
        dialogTitle = title
        fileFilter = FileNameExtensionFilter("Kotlin 脚本 (*.kts)", ScriptFiles.EXTENSION)
    }
}
