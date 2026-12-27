package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.RunStreams
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import ktsidle.core.SessionEvent
import ktsidle.core.SessionReplacedException
import ktsidle.core.SessionState
import ktsidle.core.protocol.OutputChannel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/**
 * One controller owns both entry points so the editor and the REPL provably share a
 * session (ADR-0005) and never run concurrently (ADR-0018).
 */
class SessionControllerTest {

    private class ThrowingSession : KtsSession {
        override fun executeScript(
            source: String,
            path: String?,
            args: List<String>,
            stdin: String,
            streams: RunStreams,
            workingDirectory: String?
        ): ExecutionResult = error("boom")
        override fun evaluate(expression: String, stdin: String, streams: RunStreams): ExecutionResult = error("boom")
        override fun check(source: String, path: String?): List<ScriptDiagnostic> = error("unused")
        override fun prepare(path: String, args: List<String>, workingDirectory: String?) = error("unused")
        override fun reset() = error("unused")
        override val state: SessionState = SessionState.Ready
        override fun stop() = error("unused")
        override fun restart() = error("unused")
        override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable = AutoCloseable {}
    }

    private open class RecordingConsole : ConsoleSink {
        /**
         * Copy-on-write because since ADR-0046 a run writes here while it is still running:
         * a test that watches the console for the first chunk reads it from another thread.
         */
        val entries = CopyOnWriteArrayList<Pair<String, String>>()

        val text: String get() = entries.joinToString("") { it.second }

        /** Everything except the run separators, which are asserted separately. */
        val output: String get() = entries.filterNot { it.first == "notice" }.joinToString("") { it.second }

        val notices: String get() = entries.filter { it.first == "notice" }.joinToString("") { it.second }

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
        assertEquals("hello\n", console.output)
    }

    @Test
    fun `run carries an explicit working directory to the session`() {
        val session = FakeSession()

        controller(session, RecordingConsole())
            .runScript("println(1)", "/tmp/demo.kts", emptyList(), "demo.kts", workingDirectory = "/tmp/data")

        assertEquals("/tmp/data", session.lastWorkingDirectory)
    }

    @Test
    fun `prepare carries an explicit working directory to the session`() {
        val session = FakeSession()

        controller(session, RecordingConsole()).prepare("doc.kts", emptyList(), "/tmp/data")

        assertEquals("/tmp/data", session.preparedWorkingDirectory)
    }

    @Test
    fun `evaluates expressions through the session, not the script entry point`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "", stderr = "", value = "2", valueType = "kotlin.Int"))
        val console = RecordingConsole()

        controller(session, console).evaluate("1 + 1")

        assertEquals(listOf("1 + 1"), session.expressions)
        assertTrue(session.scripts.isEmpty())
        assertEquals("=> 2  (kotlin.Int)\n", console.output)
    }

    @Test
    fun `adds a newline to output that does not end with one`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "hello", stderr = ""))

        val console = RecordingConsole()
        controller(session, console).runScript("print(\"hello\")")

        assertEquals("hello\n", console.output)
    }

    @Test
    fun `stderr goes to the console as an error`() {
        val session = FakeSession(scriptResult = ExecutionResult(stdout = "", stderr = "warn\n"))
        val console = RecordingConsole()

        controller(session, console).runScript("System.err.println(\"warn\")")

        assertEquals(listOf("error" to "warn\n"), console.entries.filterNot { it.first == "notice" })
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

        assertEquals("行 3, 列 5: 未解析的引用: foo\n", console.output)
        assertEquals("diagnostic", console.entries.single { it.first != "notice" }.first)
    }

    @Test
    fun `diagnostics without a location are still shown`() {
        val session = FakeSession(
            ExecutionResult("", "", errors = listOf(ScriptDiagnostic("依赖解析失败：找不到 'a:b:1'")))
        )
        val console = RecordingConsole()

        controller(session, console).evaluate("x")

        assertEquals("错误: 依赖解析失败：找不到 'a:b:1'\n", console.output)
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
        assertTrue(console.output.contains("  位于 Line_0_main.boom（Line_0.main.kts:1）"), console.output)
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
            "IllegalStateException: kaboom\n  位于 Line_0_main.boom（Line_0.main.kts:1）\n",
            console.output
        )
    }

    @Test
    fun `value without a reported type is printed bare`() {
        val session = FakeSession(scriptResult = ExecutionResult("", "", value = "42", valueType = null))
        val console = RecordingConsole()

        controller(session, console).evaluate("6 * 7")

        assertEquals("=> 42\n", console.output)
    }

    @Test
    fun `reports an unexpected failure as a diagnostic`() {
        val console = RecordingConsole()

        controller(ThrowingSession(), console).evaluate("x")

        assertTrue(console.text.contains("执行失败"))
        assertTrue(console.text.contains("boom"))
    }

    // ---- background failures leave a trace (ADR-0068) -----------------------

    @Test
    fun `warm-up and lookup failures are recorded and still answer empty`() {
        val session = FakeSession().apply {
            prepareFailure = IllegalStateException("warm boom")
            completeFailure = IllegalStateException("complete boom")
            callTipFailure = IllegalStateException("tip boom")
        }
        val controller = controller(session, RecordingConsole())
        val failures = mutableListOf<Pair<String, Throwable>>()
        controller.reportBackgroundFailure = { what, failure -> failures += what to failure }

        controller.prepare("doc.kts")
        var names: List<String>? = null
        controller.complete("greet") { names = it }
        var tip: String? = "sentinel"
        controller.callTip("greet") { tip = it }

        assertEquals(
            listOf("session warm-up failed", "completion lookup failed", "call tip lookup failed"),
            failures.map { it.first }
        )
        assertTrue(failures.all { it.second is IllegalStateException }, failures.toString())
        assertNull(session.prepared, "a failed warm-up must not look like it succeeded")
        assertEquals(emptyList<String>(), names)
        assertNull(tip)
    }

    @Test
    fun `a warm-up cancelled by a stop is not reported as a failure`() {
        val session = FakeSession().apply { prepareFailure = SessionReplacedException("stopped") }
        val controller = controller(session, RecordingConsole())
        val failures = mutableListOf<String>()
        controller.reportBackgroundFailure = { what, _ -> failures += what }

        controller.prepare("doc.kts")

        assertTrue(failures.isEmpty(), "a stop already told the user; it is not a warm-up failure: $failures")
    }

    @Test
    fun `an execution failure that races a stop is still logged`() {
        val console = RecordingConsole()
        lateinit var controller: SessionController
        val session = FakeSession().apply {
            interact = { controller.stop() }
            executeFailure = IllegalStateException("late boom")
        }
        controller = SessionController(session, console, direct)
        val failures = mutableListOf<Pair<String, Throwable>>()
        controller.reportBackgroundFailure = { what, failure -> failures += what to failure }

        controller.runScript("println(1)", path = "doc.kts")

        assertEquals(listOf("execution failed after stop"), failures.map { it.first })
        assertEquals("late boom", failures.single().second.message)
        assertFalse(console.text.contains("late boom"), "the stopped screen must not receive the old failure")
    }

    @Test
    fun `rejected warm-up and lookup submissions are reported and still settle their callbacks`() {
        val controller = SessionController(
            FakeSession(),
            RecordingConsole(),
            Executor { throw RejectedExecutionException("closed") }
        )
        val failures = mutableListOf<String>()
        controller.reportBackgroundFailure = { what, _ -> failures += what }

        controller.prepare("doc.kts")
        var names: List<String>? = null
        controller.complete("greet") { names = it }
        var tip: String? = "sentinel"
        controller.callTip("greet") { tip = it }

        assertEquals(
            listOf("session warm-up failed", "completion lookup failed", "call tip lookup failed"),
            failures
        )
        assertEquals(emptyList<String>(), names)
        assertNull(tip)
    }

    @Test
    fun `a callback that throws is not mistaken for a rejected lookup`() {
        val session = FakeSession().apply { completionNames = listOf("greeting") }
        val controller = SessionController(session, RecordingConsole(), direct)
        val failures = mutableListOf<String>()
        controller.reportBackgroundFailure = { what, _ -> failures += what }
        var calls = 0

        assertThrows(IllegalStateException::class.java) {
            controller.complete("gre") {
                calls++
                error("callback boom")
            }
        }

        assertEquals(1, calls, "the fallback delivery must not run after an inline callback failure")
        assertTrue(failures.isEmpty(), "a callback bug is not a rejected lookup: $failures")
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

        assertEquals("clear", console.entries.last().first)
        assertFalse(console.text.contains("hello"), "the console still shows hello: ${console.text}")
    }

    // ---- ticket 02: Stop ----------------------------------------------------

    private class BlockingSession : KtsSession {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var stops = 0
        var resets = 0
        override val state: SessionState = SessionState.Ready

        override fun executeScript(
        source: String,
        path: String?,
        args: List<String>,
        stdin: String,
        streams: RunStreams,
        workingDirectory: String?
    ): ExecutionResult {
            entered.countDown()
            release.await()
            return ExecutionResult(stdout = "stale output\n", stderr = "")
        }

        override fun prepare(path: String, args: List<String>, workingDirectory: String?) = Unit

        override fun evaluate(expression: String, stdin: String, streams: RunStreams): ExecutionResult =
            executeScript(expression, null, emptyList(), stdin, streams, null)

        /** Ticket 13: a Check must not be routed through the run path, so it stays unused here. */
        override fun check(source: String, path: String?): List<ScriptDiagnostic> = error("unused")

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
    fun `a stop while the result is being delivered drops the rest and the result callback`() {
        var controller: SessionController? = null
        val console = object : RecordingConsole() {
            override fun appendOutput(text: String) {
                super.appendOutput(text)
                if (text.startsWith("first")) controller?.stop()
            }
        }
        val session = FakeSession(
            scriptResult = ExecutionResult("first\n", "second\n", value = "42", valueType = "kotlin.Int")
        )
        controller = SessionController(session, console, direct)
        var delivered: ExecutionResult? = null

        controller.runScript("println(\"first\")", onResult = { delivered = it })

        assertTrue(console.text.contains("first"), console.text)
        assertFalse(console.text.contains("second"), "stderr arrived after Stop: ${console.text}")
        assertFalse(console.text.contains("=> 42"), "value arrived after Stop: ${console.text}")
        assertNull(delivered, "onResult ran after Stop: $delivered")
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

    /** ADR-0039: the console says where the old session ended, and whose variables died. */
    @Test
    fun `a restart writes one banner naming the discarded document`() {
        val session = FakeSession()
        val console = RecordingConsole()
        controller(session, console)

        session.emit(SessionEvent.StateChanged(SessionState.Restarting, discarded = "demo.kts"))

        val banner = console.entries.last().second
        assertEquals("notice", console.entries.last().first, "the banner is a notice, not output")
        assertTrue("重启 demo.kts" in banner, banner)
        assertTrue("变量已清空" in banner, banner)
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


    // ---- ticket 06: run blocks in the console -------------------------------

    private class SlowSession(private val millis: Long) : KtsSession {
        override fun executeScript(
        source: String,
        path: String?,
        args: List<String>,
        stdin: String,
        streams: RunStreams,
        workingDirectory: String?
    ): ExecutionResult {
            Thread.sleep(millis)
            return ExecutionResult("", "")
        }

        override fun evaluate(expression: String, stdin: String, streams: RunStreams): ExecutionResult = error("unused")
        override fun check(source: String, path: String?): List<ScriptDiagnostic> = error("unused")
        override fun prepare(path: String, args: List<String>, workingDirectory: String?) = Unit
        override fun reset() = Unit
        override val state: SessionState = SessionState.Ready
        override fun stop() = Unit
        override fun restart() = Unit
        override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable = AutoCloseable {}
    }

    @Test
    fun `a run is bracketed by a header naming the document and a footer with its duration`() {
        val console = RecordingConsole()

        controller(FakeSession(scriptResult = ExecutionResult("hello\n", "")), console)
            .runScript("println(\"hello\")", null, emptyList(), "demo.kts")

        assertTrue("—— 运行 demo.kts" in console.notices, console.notices)
        assertTrue(Regex("—— 完成  \\d+\\.\\d\\d s ——").containsMatchIn(console.notices), console.notices)
    }

    @Test
    fun `a run with no output still shows both separator lines`() {
        val console = RecordingConsole()

        controller(FakeSession(scriptResult = ExecutionResult("", "")), console)
            .runScript("val quiet = 1", null, emptyList(), "quiet.kts")

        assertTrue("—— 运行 quiet.kts" in console.notices, "the header is what proves it ran")
        assertTrue("—— 完成" in console.notices, console.notices)
    }

    @Test
    fun `diagnostics turn the footer into an error count instead of a success`() {
        val console = RecordingConsole()
        val errors = listOf(
            ScriptDiagnostic("未解析的引用: a", line = 1),
            ScriptDiagnostic("未解析的引用: b", line = 2)
        )

        controller(FakeSession(scriptResult = ExecutionResult("", "", errors = errors)), console)
            .runScript("a + b", null, emptyList(), "broken.kts")

        assertTrue("—— 结束（2 个错误）" in console.notices, console.notices)
        assertFalse("—— 完成" in console.notices, console.notices)
    }

    @Test
    fun `the shell does not open a run block`() {
        val console = RecordingConsole()

        controller(FakeSession(), console).evaluate("1 + 1")

        assertFalse("—— 运行" in console.notices, "a shell evaluation is not a script run: ${console.notices}")
        assertFalse("—— 完成" in console.notices, console.notices)
    }

    @Test
    fun `the reported duration measures the wall clock of the run`() {
        val console = RecordingConsole()

        controller(SlowSession(900), console).runScript("slow()", null, emptyList(), "slow.kts")

        val match = Regex("—— 完成  (\\d+\\.\\d\\d) s ——").find(console.notices)
        assertTrue(match != null, "no duration was reported: ${console.notices}")
        val seconds = match!!.groupValues[1].toDouble()
        assertTrue(seconds in 0.8..1.6, "reported $seconds s for a 0.9 s run")
    }

    @Test
    fun `a stopped run gets no completion line`() {
        val queued = ArrayDeque<Runnable>()
        val console = RecordingConsole()
        val controller = SessionController(FakeSession(), console, Executor { queued.addLast(it) })

        controller.runScript("first", null, emptyList(), "demo.kts")
        controller.stop()
        while (queued.isNotEmpty()) queued.removeFirst().run()

        assertTrue("—— 运行 demo.kts" in console.notices, console.notices)
        assertFalse("—— 完成" in console.notices, "a discarded run must not claim it finished")
    }

    private fun awaitIdle(controller: SessionController) {
        val deadline = System.currentTimeMillis() + 5_000
        while (controller.isBusy && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertFalse(controller.isBusy, "the controller never became idle")
    }

    // ---- ticket 13: Check (compile only) ------------------------------------

    @Test
    fun `a check compiles the document and never runs it`() {
        val session = FakeSession()
        val console = RecordingConsole()

        controller(session, console).check("val x: Int = 1", "/tmp/demo.kts", "demo.kts")

        assertEquals(listOf("val x: Int = 1" to "/tmp/demo.kts"), session.checks)
        assertTrue(session.scripts.isEmpty(), "a check must not be routed through executeScript: ${session.scripts}")
        assertEquals(0, session.resets, "a check must not reset the session")
        assertEquals(0, session.stops, "a check must not replace the execution process")
    }

    /**
     * The footer is the only feedback a clean Check produces, since it writes no output. A
     * Check that ended silently would look like the keystroke never arrived.
     */
    @Test
    fun `a clean check says so in its own words`() {
        val console = RecordingConsole()

        controller(FakeSession(), console).check("val x = 1", "/tmp/demo.kts", "demo.kts")

        assertTrue("—— 检查 demo.kts" in console.notices, console.notices)
        assertTrue("—— 检查通过" in console.notices, console.notices)
        assertFalse("—— 完成" in console.notices, "nothing ran, so nothing completed: ${console.notices}")
        assertFalse("—— 运行" in console.notices, "a check is not a run: ${console.notices}")
    }

    @Test
    fun `a failing check reports its diagnostics and counts them in the footer`() {
        val session = FakeSession()
        session.checkResult = listOf(
            ScriptDiagnostic("类型不匹配: 需要 Int，得到 String", line = 1, column = 8),
            ScriptDiagnostic("未解析的引用: y", line = 2)
        )
        val console = RecordingConsole()

        controller(session, console).check("val x: Int = \"s\"", "/tmp/demo.kts", "demo.kts")

        assertTrue("—— 检查失败（2 个错误）" in console.notices, console.notices)
        assertTrue(console.text.contains("类型不匹配"), "the diagnostic never reached the console: ${console.text}")
    }

    @Test
    fun `a check counts as busy so a run cannot start alongside it`() {
        val console = RecordingConsole()
        val queued = ArrayDeque<Runnable>()
        val controller = SessionController(FakeSession(), console, Executor { queued.addLast(it) })

        controller.check("val x = 1", "/tmp/demo.kts", "demo.kts")

        assertTrue(controller.isBusy, "a queued check must keep the run actions disabled")
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertFalse(controller.isBusy)
    }

    // ---- ADR-0046: output streams into the console --------------------------

    /**
     * A run that prints before it blocks: the console has to show the first line while the
     * run is still in flight. Waiting for the result would mean the user stares at a console
     * that says nothing until the script they are watching is over.
     */
    private class StreamingSession : KtsSession {
        val release = CountDownLatch(1)
        override val state: SessionState = SessionState.Ready

        override fun executeScript(
            source: String,
            path: String?,
            args: List<String>,
            stdin: String,
            streams: RunStreams,
            workingDirectory: String?
        ): ExecutionResult {
            streams.output?.accept(OutputChannel.Stdout, "early\n")
            release.await()
            streams.output?.accept(OutputChannel.Stdout, "late\n")
            return ExecutionResult("", "")
        }

        override fun evaluate(expression: String, stdin: String, streams: RunStreams): ExecutionResult =
            ExecutionResult("", "")

        override fun check(source: String, path: String?): List<ScriptDiagnostic> = error("unused")
        override fun prepare(path: String, args: List<String>, workingDirectory: String?) = Unit
        override fun reset() = Unit
        override fun stop() = Unit
        override fun restart() = Unit
        override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable = AutoCloseable {}
    }

    private fun awaitConsole(console: RecordingConsole, needle: String): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (console.text.contains(needle)) return true
            Thread.sleep(10)
        }
        return false
    }

    @Test
    fun `a chunk reaches the console before the run ends`() {
        val session = StreamingSession()
        val console = RecordingConsole()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val controller = SessionController(session, console, worker)

            controller.runScript("println(1)", "/tmp/demo.kts", emptyList(), "demo.kts")

            assertTrue(awaitConsole(console, "early"), "no output arrived while the run was still going")
            assertTrue(controller.isBusy, "the run had already finished, so this proves nothing")
        } finally {
            session.release.countDown()
            worker.shutdown()
            worker.awaitTermination(5, TimeUnit.SECONDS)
        }
    }

    @Test
    fun `a chunk that arrives after Stop is dropped with the rest of the run`() {
        val session = StreamingSession()
        val console = RecordingConsole()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val controller = SessionController(session, console, worker)

            controller.runScript("println(1)", "/tmp/demo.kts", emptyList(), "demo.kts")
            assertTrue(awaitConsole(console, "early"), "the first chunk never arrived")

            controller.stop()
            session.release.countDown()
            worker.shutdown()
            worker.awaitTermination(5, TimeUnit.SECONDS)

            assertFalse(console.text.contains("late"), "output from a discarded run reached the console")
        } finally {
            session.release.countDown()
            worker.shutdownNow()
        }
    }

    // ---- ADR-0046 §5: the script asks, the window answers --------------------

    /**
     * A run that calls `readLine()`. It prints what it was given, so the console proves the
     * answer travelled; `ask` counts the questions the controller had to relay.
     */
    private class WaitingSession : KtsSession {
        val asked = CountDownLatch(1)
        override val state: SessionState = SessionState.Ready

        override fun executeScript(
            source: String,
            path: String?,
            args: List<String>,
            stdin: String,
            streams: RunStreams,
            workingDirectory: String?
        ): ExecutionResult {
            asked.countDown()
            val line = streams.input?.read(null)
            streams.output?.accept(OutputChannel.Stdout, "got: ${line?.text ?: "eof"}\n")
            return ExecutionResult("", "")
        }

        override fun evaluate(expression: String, stdin: String, streams: RunStreams): ExecutionResult =
            ExecutionResult("", "")

        override fun check(source: String, path: String?): List<ScriptDiagnostic> = error("unused")
        override fun prepare(path: String, args: List<String>, workingDirectory: String?) = Unit
        override fun reset() = Unit
        override fun stop() = Unit
        override fun restart() = Unit
        override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable = AutoCloseable {}
    }

    /** One run, one waiting session, one controller — the shape every case below needs. */
    private fun waitingRun(
        waiting: MutableList<Boolean> = CopyOnWriteArrayList(),
        body: (SessionController, RecordingConsole, WaitingSession) -> Unit
    ) {
        val session = WaitingSession()
        val console = RecordingConsole()
        val worker = Executors.newSingleThreadExecutor()
        try {
            val controller = SessionController(
                session, console, worker,
                onWaitingForInput = { waiting += it }
            )
            controller.runScript("readLine()", "/tmp/demo.kts", emptyList(), "demo.kts")
            assertTrue(session.asked.await(5, TimeUnit.SECONDS), "the run never started")
            assertTrue(awaitWaiting(waiting), "the window was never told that the script is waiting")
            body(controller, console, session)
        } finally {
            worker.shutdownNow()
        }
    }

    private fun awaitWaiting(waiting: List<Boolean>): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (waiting.isNotEmpty() && waiting.last()) return true
            Thread.sleep(10)
        }
        return false
    }

    @Test
    fun `a script that asks for input tells the window and keeps the run busy`() = waitingRun { controller, console, _ ->
        assertTrue(controller.isBusy, "a run waiting for input is still running")
        assertFalse(console.text.contains("got:"), "output appeared before the answer: ${console.text}")

        controller.sendInput("ada")

        assertTrue(awaitConsole(console, "got: ada"), "the answer never reached the script: ${console.text}")
        awaitIdle(controller)
    }

    @Test
    fun `the waiting flag turns off again once the run is answered`() {
        val waiting = CopyOnWriteArrayList<Boolean>()

        waitingRun(waiting) { controller, console, _ ->
            controller.sendInput("ada")
            assertTrue(awaitConsole(console, "got: ada"), console.text)
            awaitIdle(controller)
        }

        assertEquals(listOf(true), waiting.toList().filter { it }, "the switch never went on: $waiting")
        assertFalse(waiting.last(), "the window still believes the script is waiting: $waiting")
    }

    /**
     * The execution process dies while the script sits on `readLine()`: the replacement
     * cannot take `requestLock` until the worker leaves the read, so the session's Restarting
     * transition has to end the input the same way Stop does — otherwise the window stays in
     * restarting/waiting-for-input until the user types a line into a dead run or presses Stop.
     */
    @Test
    fun `a restart while the script waits for input releases the read instead of hanging`() {
        val session = FakeSession()
        val console = RecordingConsole()
        val worker = Executors.newSingleThreadExecutor()
        val waiting = CopyOnWriteArrayList<Boolean>()
        val asked = CountDownLatch(1)
        var parked = false
        session.interact = { streams ->
            if (!parked) {
                parked = true
                asked.countDown()
                val line = streams.input?.read(null)
                streams.output?.accept(OutputChannel.Stdout, "got: ${line?.text ?: "eof"}\n")
            }
        }
        try {
            val controller = SessionController(session, console, worker, onWaitingForInput = { waiting += it })
            controller.runScript("readLine()", "/tmp/demo.kts", emptyList(), "demo.kts")
            assertTrue(asked.await(5, TimeUnit.SECONDS), "the run never asked for input")
            assertTrue(awaitWaiting(waiting), "the window was never told that the script is waiting")

            // The session reports the crash the way the real core does: Restarting, while
            // the old run still owns requestLock inside the blocked read.
            session.emit(SessionEvent.StateChanged(SessionState.Restarting))

            assertFalse(controller.sendInput("late"), "a dead run must not accept another line")
            assertTrue(awaitConsole(console, "got: eof"), "the read was never released: ${console.text}")
            awaitIdle(controller)
            assertFalse(waiting.last(), "the window still believes the script is waiting: $waiting")
        } finally {
            worker.shutdownNow()
        }
    }

    /**
     * An empty line is a line — the one answer a user cannot otherwise give, and the one that
     * must not be mistaken for end-of-input.
     */
    @Test
    fun `an empty answer is delivered as an empty line`() = waitingRun { controller, console, _ ->
        controller.sendInput("")

        assertTrue(awaitConsole(console, "got: \n"), "an empty line turned into something else: ${console.text}")
        assertFalse(console.text.contains("got: eof"), console.text)
        awaitIdle(controller)
    }

    @Test
    fun `ending the input answers null instead of waiting forever`() = waitingRun { controller, console, _ ->
        controller.endInput()

        assertTrue(awaitConsole(console, "got: eof"), "end of input never reached the script: ${console.text}")
        awaitIdle(controller)
    }

    @Test
    fun `a second Enter while the script is not asking again is refused`() = waitingRun { controller, console, _ ->
        assertTrue(controller.sendInput("first"))
        assertFalse(controller.sendInput("second"), "an extra line must not wait for the next readLine")

        assertTrue(awaitConsole(console, "got: first"), "the first answer never reached the script: ${console.text}")
        awaitIdle(controller)
        assertFalse(console.text.contains("second"), "the refused answer was delivered later: ${console.text}")
    }

    /**
     * Stop while the script is parked on `readLine()`: the worker sits in `take()`, not in a
     * socket read, so killing the child alone would leave it waiting for an answer nobody can
     * give any more. The window's Stop must end the input *and* discard the run.
     */
    @Test
    fun `stop ends the input of a waiting script instead of hanging on it`() {
        val waiting = CopyOnWriteArrayList<Boolean>()

        waitingRun(waiting) { controller, console, _ ->
            controller.stop()

            awaitIdle(controller)
            assertFalse(console.text.contains("got:"), "a discarded run still printed: ${console.text}")
            assertTrue(console.notices.contains("已停止"), console.notices)
        }

        assertFalse(waiting.last(), "the window still believes the script is waiting: $waiting")
    }
}
