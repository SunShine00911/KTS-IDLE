package ktsidle.app

import ktsidle.core.DefaultKtsSession
import java.io.File
import javax.swing.SwingUtilities
import javax.swing.UIManager

/**
 * Entry point. Usage: `kts-idle [script.kts]` — with a path, the script opens in
 * the editor (like `idle file.py`); without one the editor starts empty.
 */
fun main(args: Array<String>) {
    SwingUtilities.invokeLater {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }

        val frame = IdleFrame(DefaultKtsSession())
        args.firstOrNull()?.let { path ->
            val file = File(path)
            if (file.isFile) frame.open(file)
        }
        frame.isVisible = true
    }
}
