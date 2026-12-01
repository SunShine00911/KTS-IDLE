package ktsidle.app

import ktsidle.core.DependencyCache
import ktsidle.core.KtsSession
import java.awt.Robot
import java.awt.event.ActionEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * End-to-end acceptance inside the launch bundle (ticket 07, ADR-0012/0022).
 *
 * It drives the real [KtsIdlePanel] through the same entry points a user touches —
 * the F5 action, Reset, and the console's REPL submission — instead of calling the
 * execution core directly. Anything less would not prove the wiring, which is the
 * one thing ticket 06 could not check without a window.
 *
 * Output stays ASCII: it is read in a cmd console that may use the OEM code page.
 */
object Acceptance {

    private const val TIMEOUT_MS = 180_000L

    /** Expectations mirror the scripts shipped in `examples/`. */
    private const val DEMO_OUTPUT = "HELLO FROM A SCRIPT FILE"
    private const val REPL_ECHO = ">>> greeting"
    private const val REPL_VALUE = "=> hello from a script file  (kotlin.String)"
    private const val RESET_ERROR = "Unresolved reference: greeting"
    private const val DEPENDENCY_OUTPUT = "dependency-resolved-and-cached"

    fun run(
        session: KtsSession,
        options: AcceptanceOptions,
        out: (String) -> Unit = ::println
    ): Int {
        val problems = mutableListOf<String>()

        fun problem(message: String) {
            problems += message
            out("acceptance: $message")
        }

        fun expect(label: String, console: String, needle: String) {
            if (console.contains(needle)) {
                out("acceptance: $label")
            } else {
                problem("$label: console has no '$needle'" + tail(console))
            }
        }

        val missing = listOf(options.script, options.dependencyScript).filterNot { it.isFile }
        if (missing.isNotEmpty()) {
            missing.forEach { problem("missing example script: ${it.path} (run from the bundle root)") }
            out("ACCEPTANCE FAILED")
            return 1
        }

        var frame: IdleFrame? = null
        try {
            frame = options.screenshot?.let { target ->
                try {
                    onEdt { IdleFrame(session) }
                } catch (failure: Exception) {
                    problem("cannot open a window for the screenshot: ${failure.message}")
                    null
                }
            }
            val panel = frame?.panel ?: onEdt { KtsIdlePanel(session) }
            frame?.let { window -> onEdt { window.isVisible = true } }

            try {
                runSteps(panel, options, out, ::problem, ::expect)
                options.screenshot?.let { target -> capture(frame, target, out, ::problem) }
            } finally {
                onEdt { frame?.dispose() }
            }
        } catch (failure: Exception) {
            problem("unexpected ${failure::class.simpleName}: ${failure.message}")
        }

        if (problems.isEmpty()) {
            out("ACCEPTANCE OK")
            return 0
        }
        out("ACCEPTANCE FAILED")
        return 1
    }

    private fun runSteps(
        panel: KtsIdlePanel,
        options: AcceptanceOptions,
        out: (String) -> Unit,
        problem: (String) -> Unit,
        expect: (label: String, console: String, needle: String) -> Unit
    ) {
        fun awaitConsole(label: String): String? {
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (panel.isBusy) {
                if (System.currentTimeMillis() > deadline) {
                    problem("$label timed out after ${TIMEOUT_MS / 1000}s")
                    return null
                }
                Thread.sleep(25)
            }
            onEdt {} // let console writes already queued on the event thread land
            return onEdt { panel.consoleText() }
        }

        fun runAction(label: String) {
            onEdt {
                panel.runAction.actionPerformed(
                    ActionEvent(panel, ActionEvent.ACTION_PERFORMED, label)
                )
            }
        }

        // 1. 打开随包示例（与「文件 → 打开…」同一条路径）
        onEdt { panel.loadScript(options.script) }
        if (onEdt { panel.scriptText() } == options.script.readText()) {
            out("acceptance: opened ${options.script.name}")
        } else {
            problem("editor does not hold the contents of ${options.script.name}")
        }

        // 2. 运行：F5 绑定的是同一个 Action
        runAction("acceptance-run")
        awaitConsole("run ${options.script.name}")?.let { expect("ran the example script", it, DEMO_OUTPUT) }

        // 3. 同一个会话里的 REPL 能看到脚本声明的变量
        if (!onEdt { panel.submitRepl("greeting") }) {
            problem("the REPL rejected the line")
        } else {
            awaitConsole("evaluate greeting")?.let { console ->
                expect("REPL echoed the input", console, REPL_ECHO)
                expect("REPL reused a script variable", console, REPL_VALUE)
            }
        }

        // 4. Reset 之后脚本变量应当消失
        onEdt { panel.resetSession() }
        awaitConsole("reset")
        if (!onEdt { panel.submitRepl("greeting") }) {
            problem("the REPL rejected the line after reset")
        } else {
            awaitConsole("evaluate after reset")?.let { console ->
                expect("reset dropped the variable", console, RESET_ERROR)
            }
        }

        // 5. 依赖示例：解析到本地 Maven 缓存
        onEdt { panel.loadScript(options.dependencyScript) }
        runAction("acceptance-dependencies")
        awaitConsole("run ${options.dependencyScript.name}")?.let {
            expect("ran the dependency example", it, DEPENDENCY_OUTPUT)
        }

        val coordinate = declaredCoordinate(options.dependencyScript.readText())
        if (coordinate == null) {
            problem("${options.dependencyScript.name} declares no @file:DependsOn")
            return
        }
        val artifact = DependencyCache.local().artifact(coordinate)
        if (artifact == null) {
            problem("$coordinate is not in the local Maven cache")
            return
        }
        out("acceptance: cached $coordinate")
        val cached = stamp(artifact)

        // 5b. 再跑一次：缓存命中时不会重写磁盘上的 jar（ADR-0022）
        onEdt { panel.resetSession() }
        awaitConsole("reset before the second dependency run")
        onEdt { panel.loadScript(options.dependencyScript) }
        runAction("acceptance-dependencies-again")
        awaitConsole("run ${options.dependencyScript.name} again")?.let {
            expect("the example still runs after reset", it, DEPENDENCY_OUTPUT)
        }
        if (stamp(artifact) == cached) {
            out("acceptance: reused the cached artifact without rewriting it")
        } else {
            problem("$coordinate was rewritten on the second run, so it was not served from the cache")
        }
    }

    /** Identity of a cached file: same path, same size, same modification time. */
    private fun stamp(file: Path): String {
        val attributes = Files.readAttributes(file, BasicFileAttributes::class.java)
        return "${attributes.size()}@${attributes.lastModifiedTime()}"
    }

    /** Shows the window for a moment and captures it, so the acceptance leaves a picture. */
    private fun capture(
        frame: IdleFrame?,
        target: File,
        out: (String) -> Unit,
        problem: (String) -> Unit
    ) {
        if (frame == null) return
        try {
            target.parentFile?.mkdirs()
            Thread.sleep(800) // give Swing time to paint the console before capturing
            val bounds = onEdt { frame.bounds }
            val image = Robot().createScreenCapture(bounds)
            ImageIO.write(image, "png", target)
            out("acceptance: screenshot ${target.path}")
        } catch (failure: Exception) {
            problem("screenshot failed: ${failure.message}")
        }
    }

    /** `<T>` result of a block on the event thread; exceptions surface to the caller. */
    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: Result<T>? = null
        SwingUtilities.invokeAndWait { outcome = runCatching(block) }
        return outcome!!.getOrThrow()
    }

    /** Last chunk of the console, ASCII only — it may be printed to an OEM code page. */
    private fun tail(console: String): String {
        val text = console.takeLast(1200).map { if (it.code in 0x20..0x7E || it == '\n') it else '?' }.joinToString("")
        return if (text.isBlank()) "" else "; console tail:\n$text"
    }
}

/** The coordinate a script asks for, so the acceptance does not keep a second copy of it. */
internal fun declaredCoordinate(source: String): String? =
    Regex("@file:DependsOn\\s*\\(\\s*\"([^\"]+)\"").find(source)?.groupValues?.get(1)

