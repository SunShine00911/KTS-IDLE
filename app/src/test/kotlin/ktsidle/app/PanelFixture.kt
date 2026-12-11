package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.Executor
import javax.swing.SwingUtilities

/**
 * The harness every panel suite shares: one panel, one fake session, one temporary
 * directory (ADR-0011).
 *
 * The suites are split by what they exercise — session, documents, files, find, console,
 * view, menu — but all of them build the same panel, so the seams that reach into it (the
 * run dialog, the settings store, the status bar) live here once instead of seven times.
 * Nothing here decides whether a test passes; the assertions stay in the suites.
 */
abstract class PanelFixture {

    @TempDir
    lateinit var dir: File

    internal fun session(stdout: String = "") = FakeSession(
        scriptResult = ExecutionResult(stdout = stdout, stderr = ""),
        evaluation = { ExecutionResult("", "", value = it, valueType = "kotlin.String") }
    )

    internal val direct = Executor { it.run() }

    internal val isWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    /**
     * ADR-0024 refuses to run a document that has no file — pressing Run on an untitled
     * document raises Save As, which blocks the event thread. Tests give the editor a file
     * first, holding whatever text they have already typed.
     */
    internal fun withFile(panel: KtsIdlePanel, name: String = "run.kts") {
        val file = File(dir, name)
        file.writeText(panel.scriptText())
        onEdt { panel.loadScript(file) }
    }

    internal fun drainEdt() = SwingUtilities.invokeAndWait {}

    internal fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: T? = null
        SwingUtilities.invokeAndWait { outcome = block() }
        @Suppress("UNCHECKED_CAST")
        return outcome as T
    }

    internal fun failing() = ScriptDiagnostic(
        message = "IllegalStateException: kaboom",
        line = 2,
        frames = listOf(ScriptFrame("Line_0_main", "boom", "Line_0.main.kts", 2, isUserCode = true))
    )

    internal fun panelWithArgs(
        fake: FakeSession = session(),
        settings: Settings = MemorySettings()
    ) = KtsIdlePanel(fake, direct, RunArguments(settings), StandardInput(settings))

    /**
     * Test seam for the run dialog: answers the argument line, leaves standard input empty.
     * Cases that need both use [promptInputs] instead.
     */
    internal fun KtsIdlePanel.promptArguments(block: (String) -> String?) {
        argumentsPrompt = { initial, _ -> block(initial)?.let { ScriptDialogs.RunInputs(it, "") } }
    }

    /** Test seam for the run dialog: answers both fields; null cancels. */
    internal fun KtsIdlePanel.promptInputs(block: (String, String) -> ScriptDialogs.RunInputs?) {
        argumentsPrompt = block
    }

    internal fun panelWithStore(settings: Settings = MemorySettings()) = KtsIdlePanel(
        session(),
        direct,
        RunArguments(settings),
        standardInput = StandardInput(settings),
        recentFiles = RecentFiles(settings)
    )

    internal fun panelWithText(text: String, name: String = "edit.kts"): KtsIdlePanel {
        val panel = KtsIdlePanel(session(), direct)
        val file = File(dir, name).apply { writeText(text) }
        panel.loadScript(file)
        return panel
    }

    /**
     * One snapshot of the status line, taken on the EDT.
     *
     * Reading it from the test thread twice around an assertion is a race: the window updates
     * the label while the first read is being decided, so `assertFalse("x" in statusText(),
     * statusText())` could test the old text and print the new one — a failure that says
     * "expected false but was true" while showing a message that plainly lacks the string.
     */
    internal fun statusLine(panel: KtsIdlePanel): String = onEdt { panel.statusText() }

    /** Polls a flag the controller posts to the event thread; the answer is the whole point. */
    internal fun awaitAwaiting(panel: KtsIdlePanel, want: Boolean = true): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            drainEdt()
            if (panel.isAwaitingInput() == want) return true
            Thread.sleep(10)
        }
        return false
    }

    internal fun awaitAnswer(answers: List<String>, expected: String): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (answers.contains(expected)) return true
            Thread.sleep(10)
        }
        return false
    }
}
