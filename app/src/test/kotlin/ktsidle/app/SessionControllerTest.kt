package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import ktsidle.core.SessionEvent
import ktsidle.core.SessionState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * One controller owns both entry points so the editor and the REPL provably share a
 * session (ADR-0005) and never run concurrently (ADR-0018).
 */
class SessionControllerTest {

    private class ThrowingSession : KtsSession {
        override fun executeScript(source: String, path: String?, args: List<String>): ExecutionResult =
            throw IllegalStateException("boom")
        override fun evaluate(expression: String): ExecutionResult = throw IllegalStateException("boom")
        override fun prepare(path: String, args: List<String>) = error("unused")
        override fun reset() = error("unused")
        override val state: SessionState = SessionState.Ready
        override fun stop() = error("unused")
        override fun restart() = error("unused")
        override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable = AutoCloseable {}
    }

    private open class RecordingConsole : ConsoleSink {
        val entries = mutableListOf<Pair<String, String>>()

        val text: String get() = entries.joinToString("") { it.second }

        override fun appendOutput(text: String) {
            entries += "output" to text
        }

        override fun appendError(text: String) {
            entries += "error" to text
        }

        override fun appendDiagnostic(text: String) {
            entries += "diagnostic" to text
        }

        override fun appendInput(text: String) {
            entries += "input" to text
        }

        override fun appendNotice(text: String) {
            entries += "notice" to text
        }

        override fun clear() {
            entries.clear()
            entries += "clear" to ""
        }
    }

    /** A sink that can draw frames; the controller should hand it the diagnostic itself. */
    private class StructuredRecordingConsole : RecordingConsole(), StructuredConsoleSink {
        val diagnostics = mutableListOf<ScriptDiagnostic>()

        override fun appendDiagnostic(diagnostic: ScriptDiagnostic) {
            diagnostics += diagnostic
            entries += "diagnostic" to DiagnosticText.plainText(diagnostic)
        }
    }

    private val direct = Executor { it.run() }

    private fun controller(session: KtsSession, console: RecordingConsole, onRunning: (Boolean) -> Unit = {}) =
        SessionController(session, console, direct, onRunningChanged = onRunning)

    @Test
    fun `runs the current source through the session`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "hello\n", stderr = ""))
        val console = RecordingConsole()

        controller(session, console).runScript("println(\"hello\")")

        assertEquals(listOf("println(\"hello\")"), session.scripts)
        assertEquals("hello\n", console.text)
    }

    @Test
    fun `evaluates expressions through the session, not the script entry point`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "", stderr = "", value = "2", valueType = "kotlin.Int"))
        val console = RecordingConsole()

        controller(session, console).evaluate("1 + 1")

        assertEquals(listOf("1 + 1"), session.expressions)
        assertTrue(session.scripts.isEmpty())
        assertEquals("=> 2  (kotlin.Int)\n", console.text)
    }

    @Test
    fun `adds a newline to output that does not end with one`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "hello", stderr = ""))

        val console = RecordingConsole()
        controller(session, console).runScript("print(\"hello\")")

        assertEquals("hello\n", console.text)
    }

    @Test
    fun `stderr goes to the console as an error`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "", stderr = "warn\n"))
        val console = RecordingConsole()

        controller(session, console).runScript("System.err.println(\"warn\")")

        assertEquals(listOf("error" to "warn\n"), console.entries)
    }

    @Test
    fun `diagnostics carry their location when the core supplies one`() {
        val session = FakeSession(
            ExecutionResult(
                stdout = "",
                stderr = "",
                errors = listOf(ScriptDiagnostic("未解析的引用: foo", line = 3, column = 5))
            )
        )
        val console = RecordingConsole()

        controller(session, console).runScript("foo")

        assertEquals("行 3, 列 5: 未解析的引用: foo\n", console.text)
        assertEquals("diagnostic", console.entries.single().first)
    }

    @Test
    fun `diagnostics without a location are still shown`() {
        val session = FakeSession(
            ExecutionResult("", "", errors = listOf(ScriptDiagnostic("依赖解析失败：找不到 'a:b:1'")))
        )
        val console = RecordingConsole()

        controller(session, console).evaluate("x")

        assertEquals("错误: 依赖解析失败：找不到 'a:b:1'\n", console.text)
    }

    /**
     * Ticket 04: a window needs the frames themselves, not a flattened string, or the
     * `file:line` fragments could never become links.
     */
    @Test
    fun `a structured console receives the diagnostic with its frames`() {
        val diagnostic = ScriptDiagnostic(
            message = "IllegalStateException: kaboom",
            frames = listOf(ScriptFrame("Line_0_main", "boom", "Line_0.main.kts", 1, isUserCode = true))
        )
        val console = StructuredRecordingConsole()

        controller(FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(diagnostic))), console)
            .runScript("boom()")

        assertEquals(listOf(diagnostic), console.diagnostics)
        assertTrue(console.text.contains("  at Line_0_main.boom (Line_0.main.kts:1)"), console.text)
    }

    @Test
    fun `a text-only console still gets the same words`() {
        val diagnostic = ScriptDiagnostic(
            "IllegalStateException: kaboom",
            frames = listOf(ScriptFrame("Line_0_main", "boom", "Line_0.main.kts", 1, isUserCode = true))
        )
        val console = RecordingConsole()

        controller(FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(diagnostic))), console)
            .runScript("boom()")

        assertEquals(
            "IllegalStateException: kaboom\n  at Line_0_main.boom (Line_0.main.kts:1)\n",
            console.text
        )
    }

    @Test
    fun `value without a reported type is printed bare`() {
        val session = FakeSession(scriptResult = ExecutionResult("", "", value = "42", valueType = null))
        val console = RecordingConsole()

        controller(session, console).evaluate("6 * 7")

        assertEquals("=> 42\n", console.text)
    }

    @Test
    fun `reports an unexpected failure as a diagnostic`() {
        val console = RecordingConsole()

        controller(ThrowingSession(), console).evaluate("x")

        assertTrue(console.text.contains("执行失败"))
        assertTrue(console.text.contains("boom"))
    }

    @Test
    fun `a queued task keeps the controller busy until it finishes`() {
        val queued = ArrayDeque<Runnable>()
        val console = RecordingConsole()
        val states = mutableListOf<Boolean>()
        val controller = SessionController(
            FakeSession(scriptResult = ExecutionResult("", "")),
            console,
            Executor { queued.addLast(it) },
            onRunningChanged = { states += it }
        )

        controller.runScript("1")
        controller.evaluate("2")
        assertEquals(listOf(true), states)

        queued.removeFirst().run()
        assertEquals(listOf(true), states, "the second task is still queued")

        queued.removeFirst().run()
        assertEquals(listOf(true, false), states)
    }

    @Test
    fun `toggles the running state around both entry points`() {
        val states = mutableListOf<Boolean>()
        val session = FakeSession(scriptResult = ExecutionResult("", ""))

        val controller = controller(session, RecordingConsole()) { states += it }
        controller.runScript("1")
        controller.evaluate("1")

        assertEquals(listOf(true, false, true, false), states)
    }

    @Test
    fun `reset clears the session and leaves the console history in place`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "hello\n", stderr = ""))
        val console = RecordingConsole()
        val controller = controller(session, console)
        controller.runScript("println(\"hello\")")

        controller.reset()

        assertEquals(1, session.resets)
        assertTrue(console.text.contains("hello"), "history should survive a reset")
        assertEquals("notice", console.entries.last().first)
        assertTrue(console.entries.last().second.contains("会话已重置"))
    }

    @Test
    fun `clearing empties the console`() {
        val session = FakeSession(scriptResult = ExecutionResult("hello", ""))
        val console = RecordingConsole()
        val controller = controller(session, console)
        controller.runScript("println(\"hello\")")

        controller.clearOutput()

        assertEquals(listOf("clear" to ""), console.entries)
        assertFalse(console.text.contains("hello"))
    }

    // ---- ticket 02: Stop ----------------------------------------------------

    private class BlockingSession : KtsSession {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var stops = 0
        var resets = 0
        override val state: SessionState = SessionState.Ready

        override fun executeScript(source: String, path: String?, args: List<String>): ExecutionResult {
            entered.countDown()
            release.await()
            return ExecutionResult(stdout = "stale output\n", stderr = "")
        }

        override fun prepare(path: String, args: List<String>) = Unit

        override fun evaluate(expression: String): ExecutionResult = executeScript(expression)

        override fun reset() {
            resets++
        }

        override fun stop() {
            stops++
        }

        override fun restart() = stop()

        override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable = AutoCloseable {}
    }

    @Test
    fun `stop discards the result that was still in flight`() {
        val session = BlockingSession()
        val console = RecordingConsole()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val controller = SessionController(session, console, worker)
            controller.runScript("""println("stale output")""")
            assertTrue(session.entered.await(5, TimeUnit.SECONDS), "the run never started")

            val stopStarted = System.nanoTime()
            controller.stop()
            val stopMs = (System.nanoTime() - stopStarted) / 1_000_000

            session.release.countDown()
            awaitIdle(controller)

            assertEquals(1, session.stops)
            assertTrue(stopMs < 1_000, "stop blocked the caller for $stopMs ms")
            assertFalse(
                console.text.contains("stale output"),
                "output from a stopped run reached the console: ${console.text}"
            )
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun `stop drops queued work instead of running it afterwards`() {
        val queued = ArrayDeque<Runnable>()
        val session = FakeSession(scriptResult = ExecutionResult("", ""))
        val console = RecordingConsole()
        val controller = SessionController(session, console, Executor { queued.addLast(it) })

        controller.runScript("first")
        controller.evaluate("second")
        controller.stop()

        while (queued.isNotEmpty()) queued.removeFirst().run()

        assertTrue(session.scripts.isEmpty(), "a stopped queue still ran ${session.scripts}")
        assertTrue(session.expressions.isEmpty(), "a stopped queue still ran ${session.expressions}")
    }

    @Test
    fun `stop says that the variables are gone, not just that it stopped`() {
        val console = RecordingConsole()
        val controller = controller(FakeSession(), console)

        controller.stop()

        val notice = console.entries.last().second
        assertEquals("notice", console.entries.last().first)
        assertTrue("已停止" in notice, notice)
        assertTrue("变量已清空" in notice, notice)
    }

    @Test
    fun `session notices are forwarded to the console as notices`() {
        val session = FakeSession()
        val console = RecordingConsole()
        controller(session, console)

        session.emit(SessionEvent.Notice("执行进程已退出（code 1），会话已重置"))

        assertTrue("执行进程已退出" in console.text, console.text)
        assertEquals("notice", console.entries.single().first)
    }

    @Test
    fun `session state changes reach the ui callback`() {
        val session = FakeSession()
        val seen = mutableListOf<SessionState>()
        SessionController(session, RecordingConsole(), direct, onStateChanged = { seen += it })

        session.currentState = SessionState.Restarting
        session.emit(SessionEvent.StateChanged(SessionState.Restarting))

        assertEquals(listOf<SessionState>(SessionState.Restarting), seen)
    }

    private fun awaitIdle(controller: SessionController) {
        val deadline = System.currentTimeMillis() + 5_000
        while (controller.isBusy && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse(controller.isBusy, "the controller never became idle")
    }
}
