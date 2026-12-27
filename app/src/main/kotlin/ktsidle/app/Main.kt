package ktsidle.app

import ktsidle.core.i18n.AppLanguage
import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.LanguagePreference
import ktsidle.core.ProcessSession
import java.io.File
import javax.swing.JOptionPane
import javax.swing.SwingUtilities
import javax.swing.UIManager
import kotlin.system.exitProcess

/** The second launch did not become an instance (ADR-0034); 2 already means "bad arguments". */
private const val EXIT_ALREADY_RUNNING = 3

/**
 * Keeps the console attached instead of `start javaw`. The batch launcher routes it to its
 * console branch; the application ignores it, so the flag never becomes a document path.
 */
private const val CONSOLE_FLAG = "--console"

/**
 * Entry point. Usage: `kts-idle [script.kts]` — with a path, the script opens in
 * the editor (like `idle file.py`); without one the editor starts empty.
 *
 * Scripts run in a separate execution process (ADR-0023). The session is started here and
 * closed on shutdown, so both console modes and the window share one lifecycle.
 *
 * `--selftest` runs headlessly and exits, so the packaged runtime can be verified
 * without a display (ticket 06). `--acceptance` drives the real panel through the
 * ticket 07 scenario (a window opens only for an optional screenshot); both are console
 * modes of the launcher.
 * single-instance guard of ADR-0034 *here*: the self-check never touches the home, and the
 * acceptance driver makes a home of its own, so neither can collide with a window that is
 * already open.
 *
 * Logging is installed before anything else can fail, and a start-up failure ends in a
 * dialog naming the log: the launcher hides stderr, so "no window and no message" was the
 * whole symptom a user could report (ADR-0041).
 */
fun main(rawArgs: Array<String>) {
    // `--console` is a launcher switch, not an application argument; dropping it here keeps
    // it from being mistaken for a script path below.
    val args = rawArgs.filterNot { it == CONSOLE_FLAG }
    // The two self-check modes promise not to touch the home (ADR-0034) and are read from a
    // real terminal, so a log file there would be both a side effect and a second copy.
    if (args.none { it == "--selftest" || it == "--acceptance" }) {
        AppLog.install()
    }
    AppLog.installUncaughtHandler()
    try {
        launch(args)
    } catch (error: Throwable) {
        AppLog.report("main failed", error)
        throw error
    }
}

private fun launch(args: List<String>) {
    if (args.firstOrNull() == "--selftest") {
        val session = ProcessSession()
        val code = try {
            SelfTest.run(session)
        } finally {
            session.close()
        }
        exitProcess(code)
    }

    val text = AppText(LanguagePreference().resolve())
    val acceptance = try {
        AcceptanceOptions.parse(args, text)
    } catch (invalid: IllegalArgumentException) {
        System.err.println(text.format("main.argError", invalid.message))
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
        runCatching { startWindow(args, text) }.onFailure { reportStartupFailure(it, text) }
    }
}

/**
 * The window never appeared, so the only way to say why is a dialog. It carries the log
 * path: a user can paste that, and a stack they cannot see is worthless.
 */
private fun reportStartupFailure(error: Throwable, text: AppText) {
    AppLog.report("start-up failed", error)
    val log = AppLog.location
    val reason = error.message ?: error::class.java.simpleName
    val message = if (log != null) {
        text.format("main.startupFailedBody", reason, log.absolutePath)
    } else {
        val windows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        text.format(if (windows) "main.startupFailedNoLog" else "main.startupFailedNoLogPlain", reason)
    }
    runCatching {
        JOptionPane.showMessageDialog(null, message, text["main.startupFailedTitle"], JOptionPane.ERROR_MESSAGE)
    }.onFailure { dialogFailure ->
        // If the look-and-feel is what broke, the dialog cannot open either; the log can.
        AppLog.report("start-up dialog failed", dialogFailure)
    }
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
private fun startWindow(args: List<String>, text: AppText) {
    runCatching { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()) }
        .onFailure { AppLog.report("look and feel failed", it) }

    val session = ProcessSession()
    val home = File(System.getProperty("user.home"))
    var window: IdleFrame? = null
    val claim = Instance.own(home) { command -> SwingUtilities.invokeLater { window?.accept(command) } }
    val holdsHome = claim is Claim.Held
    when (claim) {
        // Single-instance guard: while this process holds the home, no other window can be
        // writing a scratch temp, so leftover temps and the fixed scratch file are residue
        // of a crash or a busy exit (ADR-0063).
        is Claim.Held -> Scratch.sweepLeftovers(home)
        Claim.Taken -> exitProcess(refuse(home, args, text))
        is Claim.Unavailable -> System.err.println(text.format("main.lockUnavailable", claim.reason))
    }

    // A closed window ends the JVM; without this the execution process would outlive it.
    // The fixed scratch path is cleaned after the session so a run that was still busy when
    // the window closed cannot leave its temp behind (ADR-0063). Registered only after the
    // claim, and only a process holding the lock may delete it: a refused second launch
    // exits above and must not remove the running window's scratch file.
    Runtime.getRuntime().addShutdownHook(Thread({
        session.close()
        if (holdsHome) Scratch.discard(Scratch.file(home))
    }, "kts-session-close"))

    // ADR-0024: no warm-up at start-up. The process is spawned once a document is bound
    // to disk, because `__FILE__` is fixed at spawn; warming a placeholder would be
    // discarded by the first real run.
    val frame = IdleFrame(session)
    window = frame
    // Any path reaches the panel's own open path: a typo'd or unreadable argument must
    // produce the same status line and dialog as opening it from the menu (ADR-0068), not
    // an empty window that silently ignored what the user asked for.
    args.firstOrNull()?.let { path -> frame.open(File(path)) }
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
private fun refuse(home: File, args: List<String>, text: AppText): Int {
    val requested = args.firstOrNull()?.let(::File)
    val handed = Instance.handOver(home, requested?.let { Instance.openCommand(it.absolutePath) } ?: Instance.RAISE)
    if (handed) return 0

    val holder = Instance.holder(home)
    val chinese = text.language == AppLanguage.ZH_CN
    val who = listOfNotNull(
        holder?.pid?.let { "pid $it" },
        holder?.host,
        holder?.since?.let { text.format("main.instanceWhoStarted", it) }
    ).joinToString(if (chinese) "，" else ", ")
    val presence = if (who.isEmpty()) "" else if (chinese) "（$who）" else " ($who)"
    val outcome = if (requested != null) {
        text.format("main.handOverFailed", requested.name)
    } else {
        text["main.launchCancelled"]
    }
    JOptionPane.showMessageDialog(
        null,
        text.format("main.alreadyRunning", presence, outcome),
        text["main.alreadyRunningTitle"],
        JOptionPane.INFORMATION_MESSAGE
    )
    return EXIT_ALREADY_RUNNING
}
