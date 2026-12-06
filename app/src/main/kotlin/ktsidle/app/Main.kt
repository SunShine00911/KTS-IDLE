package ktsidle.app

import ktsidle.core.ProcessSession
import java.io.File
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

/** The second launch did not become an instance (ADR-0034); 2 already means "bad arguments". */
private const val EXIT_ALREADY_RUNNING = 3

/**
 * Entry point. Usage: `kts-idle [script.kts]` — with a path, the script opens in
 * the editor (like `idle file.py`); without one the editor starts empty.
 *
 * Scripts run in a separate execution process (ADR-0023). The session is started here and
 * closed on shutdown, so both console modes and the window share one lifecycle.
 *
 * `--selftest` runs headlessly and exits, so the packaged runtime can be verified
 * without a display (ticket 06). `--acceptance` drives the real window through the
 * ticket 07 scenario; both are console modes of the launcher. Neither is subject to the
 * single-instance guard of ADR-0034 *here*: the self-check never touches the home, and the
 * acceptance driver makes a home of its own, so neither can collide with a window that is
 * already open.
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

    SwingUtilities.invokeLater { startWindow(args.toList()) }
}

/**
 * Opens the window — unless another instance already holds this home, in which case the
 * request is handed over to it and this process exits (ADR-0034).
 *
 * The lock comes before the frame: a refusal should cost a dialog, not a window that opens
 * and dies. The mailbox, though, is wired to a holder because it can fire before the frame
 * exists; that early request is one the user just made, so it waits on the event thread
 * instead of being dropped.
 */
private fun startWindow(args: List<String>) {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }

    val session = ProcessSession()
    // A closed window ends the JVM; without this the execution process would outlive it.
    Runtime.getRuntime().addShutdownHook(Thread({ session.close() }, "kts-session-close"))

    val home = File(System.getProperty("user.home"))
    var window: IdleFrame? = null
    val claim = Instance.own(home) { command -> SwingUtilities.invokeLater { window?.accept(command) } }
    when (claim) {
        is Claim.Held -> Unit
        Claim.Taken -> exitProcess(refuse(home, args))
        is Claim.Unavailable -> System.err.println("无法建立单实例锁（${claim.reason}）；本次照常启动")
    }

    // ADR-0024: no warm-up at start-up. The process is spawned once a document is bound
    // to disk, because `__FILE__` is fixed at spawn; warming a placeholder would be
    // discarded by the first real run.
    val frame = IdleFrame(session)
    window = frame
    args.firstOrNull()?.let { path -> File(path).takeIf { it.isFile }?.let(frame::open) }
    frame.isVisible = true
}

/**
 * Hands this launch's request to the instance that holds [home] (ADR-0034).
 *
 * A successful hand-over shows nothing: the window coming forward — and, with a path, the
 * script opening in it — *is* the receipt. A dialog there would put a click between the user
 * and what they asked for, and it would block a double-click from a file manager.
 *
 * Exit code 0 when the holder accepted the request (the command the user typed did take
 * effect, even though this process did not become the instance), 3 when it did not.
 */
private fun refuse(home: File, args: List<String>): Int {
    val requested = args.firstOrNull()?.let(::File)
    val handed = Instance.handOver(home, requested?.let { Instance.openCommand(it.absolutePath) } ?: Instance.RAISE)
    if (handed) return 0

    val holder = Instance.holder(home)
    val who = listOfNotNull(
        holder?.pid?.let { "pid $it" },
        holder?.host,
        holder?.since?.let { "$it 启动" }
    ).joinToString("，")
    val presence = if (who.isEmpty()) "" else "（$who）"
    val outcome = if (requested != null) {
        "这次没能把 ${requested.name} 交给它，请在那个窗口里打开。"
    } else {
        "本次启动已取消，切换到那个窗口即可。"
    }
    JOptionPane.showMessageDialog(
        null,
        "KTS Idle 已在运行$presence。$outcome",
        "KTS Idle",
        JOptionPane.INFORMATION_MESSAGE
    )
    return EXIT_ALREADY_RUNNING
}
