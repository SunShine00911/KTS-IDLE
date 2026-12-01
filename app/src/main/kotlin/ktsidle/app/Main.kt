package ktsidle.app

import ktsidle.core.DefaultKtsSession
import java.io.File
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

/**
 * Entry point. Usage: `kts-idle [script.kts]` — with a path, the script opens in
 * the editor (like `idle file.py`); without one the editor starts empty.
 *
 * `--selftest` runs headlessly and exits, so the packaged runtime can be verified
 * without a display (ticket 06). `--acceptance` drives the real window through the
 * ticket 07 scenario; both are console modes of the launcher.
 */
fun main(args: Array<String>) {
    if (args.firstOrNull() == "--selftest") {
        exitProcess(SelfTest.run())
    }

    val acceptance = try {
        AcceptanceOptions.parse(args.toList())
    } catch (invalid: IllegalArgumentException) {
        System.err.println("参数错误：${invalid.message}")
        exitProcess(2)
    }
    if (acceptance != null) {
        exitProcess(Acceptance.run(DefaultKtsSession(), acceptance))
    }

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
