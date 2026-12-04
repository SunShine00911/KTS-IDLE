package ktsidle.app

import ktsidle.core.ProcessSession
import java.io.File
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

/**
 * Entry point. Usage: `kts-idle [script.kts]` — with a path, the script opens in
 * the editor (like `idle file.py`); without one the editor starts empty.
 *
 * Scripts run in a separate execution process (ADR-0023). The session is started here and
 * closed on shutdown, so both console modes and the window share one lifecycle.
 *
 * `--selftest` runs headlessly and exits, so the packaged runtime can be verified
 * without a display (ticket 06). `--acceptance` drives the real window through the
 * ticket 07 scenario; both are console modes of the launcher.
 */
fun main(args: Array<String>) {
    if (args.firstOrNull() == "--selftest") {
        val session = ProcessSession()
        val code = try {
            SelfTest.run(session)
        } finally {
            session.close()
        }
        exitProcess(code)
    }

    val acceptance = try {
        AcceptanceOptions.parse(args.toList())
    } catch (invalid: IllegalArgumentException) {
        System.err.println("参数错误：${invalid.message}")
        exitProcess(2)
    }
    if (acceptance != null) {
        val session = ProcessSession()
        val code = try {
            Acceptance.run(session, acceptance)
        } finally {
            session.close()
        }
        exitProcess(code)
    }

    SwingUtilities.invokeLater {
        runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }

        val session = ProcessSession()
        // A closed window ends the JVM; without this the execution process would outlive it.
        Runtime.getRuntime().addShutdownHook(Thread({ session.close() }, "kts-session-close"))

        // ADR-0024: no warm-up at start-up. The process is spawned once a document is bound
        // to disk, because `__FILE__` is fixed at spawn; warming a placeholder would be
        // discarded by the first real run.

        val frame = IdleFrame(session)
        args.firstOrNull()?.let { path ->
            val file = File(path)
            if (file.isFile) frame.open(file)
        }
        frame.isVisible = true
    }
}
