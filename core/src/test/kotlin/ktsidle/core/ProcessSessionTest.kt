package ktsidle.core

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import ktsidle.core.protocol.Capture
import ktsidle.core.protocol.OutputChannel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * The execution process (ADR-0023, ticket 01): a real child JVM, not a fake.
 *
 * Every case here is about process **identity or lifetime** — a cold start, a close, a context
 * change that must spawn a replacement — so each one gets its own child and pays its own cold
 * start. That is the subject, not overhead.
 *
 * The shared contract over the wire lives in [ProcessSessionContractTest], which reuses one
 * child for the whole class (ADR-0035). Before the split both stories shared a class and 36
 * cases paid 36 cold starts: 310 s, two thirds of the core suite.
 */
@Tag("process")
class ProcessSessionTest {

    private val process = ProcessSession()

    @org.junit.jupiter.api.BeforeEach
    fun setUp() {
        process.start()
    }

    @org.junit.jupiter.api.AfterEach
    fun tearDown() {
        process.close()
    }

    @Test
    fun `child is a separate process with a stable pid`() {
        val pid = process.childPid

        assertNotNull(pid)
        assertEquals(pid, process.childPid)
        assertTrue(process.startupMillis > 0, "startup time should be measured")
    }

    @Test
    fun `reset keeps the same child process`() {
        val before = process.childPid

        process.reset()

        assertEquals(before, process.childPid, "reset must not replace the execution process")
    }

    /**
     * A child can be started before any document is open (the smoke path and `--selftest`).
     * Shell fragments do not need a context, so the process still answers them.
     */
    @Test
    fun `a child started without a context still evaluates`() {
        assertEquals("2", process.evaluate("1 + 1").value)
    }

    /**
     * ADR-0024: a different context is a **new process**, not a silent rebuild inside the old
     * one. The difference is observable — variables die either way — but only a new process
     * keeps the parent's state machine (`Restarting`, startup budget) honest.
     */
    @Test
    fun `a different document replaces the child process`() {
        val first = File(System.getProperty("java.io.tmpdir"), "ktsidle-ctx-a.kts").absolutePath
        val second = File(System.getProperty("java.io.tmpdir"), "ktsidle-ctx-b.kts").absolutePath

        process.executeScript("println(__FILE__)", first)
        val before = process.childPid

        val result = process.executeScript("println(__FILE__)", second)

        assertEquals(second, result.stdout.trim())
        assertNotEquals(before, process.childPid, "a new context must spawn a new child")
    }

    @Test
    fun `the same document keeps the child process`() {
        val path = File(System.getProperty("java.io.tmpdir"), "ktsidle-ctx-same.kts").absolutePath

        process.executeScript("val ctxWarm = 1", path)
        val before = process.childPid

        process.executeScript("val ctxMore = 2", path)

        assertEquals(before, process.childPid, "same context must not respawn")
        assertEquals("3", process.evaluate("ctxWarm + ctxMore").value)
    }

    /**
     * S5: switching documents silently drops every variable, so the user has to be told why.
     * The acceptance script matches this wording verbatim, which makes it a contract, not
     * a log line — hence the exact-string assertion.
     */
    @Test
    fun `a different document announces that the session was reset`() {
        val notices = java.util.concurrent.CopyOnWriteArrayList<String>()
        process.addListener { event ->
            if (event is SessionEvent.Notice) notices += event.message
        }
        val tmp = System.getProperty("java.io.tmpdir")
        process.executeScript("val ctxGone = 1", File(tmp, "ktsidle-notice-a.kts").absolutePath)

        process.executeScript("println(2)", File(tmp, "ktsidle-notice-b.kts").absolutePath)

        assertTrue(
            notices.any { it == "运行上下文已改变，会话已重置（文件：ktsidle-notice-b.kts）" },
            "expected the reset notice, got $notices"
        )
    }

    @Test
    fun `requests are answered in order under repeated use`() {
        repeat(20) { index ->
            val result = process.evaluate("val case$index = $index; case$index")
            assertEquals(index.toString(), result.value)
        }
    }

    @Test
    fun `close terminates the child`() {
        val pid = process.childPid
        assertNotNull(pid)
        val child = pid ?: return

        process.close()

        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && isAlive(child)) Thread.sleep(50)
        assertTrue(!isAlive(child), "child process $child survived close()")
    }

    @Test
    fun `a second start is a no-op`() {
        val pid = process.childPid

        process.start()

        assertEquals(pid, process.childPid)
    }

    /**
     * ADR-0024's startup budget, measured the way [ProcessSessionLifecycleTest] measures a
     * rebuild: the cheapest of three attempts rather than one wall clock.
     *
     * Two things make a flat 8 s a coin flip rather than a gate. Contention — the same 4.4 s
     * start came in at 9–11 s when `:app:test` ran beside this class, and the job took 19
     * minutes instead of 14. And the box itself — on the shared runner all three attempts
     * measured [8671, 8272, 8494] ms, so no sampling can bring it under 8 s: that hardware is
     * about twice as slow at a JVM start plus compiler warm-up, and there is nothing in our
     * code to fix. The cheapest of three removes the first; the budget has to absorb the
     * second, so it scales on CI while still failing a start that really regressed.
     *
     * The message prints every attempt, so the next reader can tell contention (one slow
     * sample) from a slow machine (all three) from a regression (all three, far above).
     */
    @Test
    fun `cold start stays inside the ticket budget`() {
        val attempts = (1..3).map {
            ProcessSession().use { fresh ->
                fresh.start()
                fresh.startupMillis
            }
        }

        val budget = coldStartBudgetMs()
        assertTrue(
            attempts.min() in 1..budget,
            "cold starts took $attempts ms (cheapest ${attempts.min()}), budget is $budget ms"
        )
    }

    private companion object {
        /**
         * The ticket's 8 s, widened to 3× where the hardware is the limit rather than the code.
         * GitHub sets `CI=true`; a developer machine, where the spike measured 4.4 s, keeps the
         * real number so a regression is caught before it is pushed.
         */
        fun coldStartBudgetMs(): Long = if (System.getenv("CI") != null) 24_000 else 8_000
    }

    @Test
    fun `warm round trip stays inside the ticket budget`() {
        repeat(3) { process.evaluate("1 + 1") } // discount the first post-warm-up compile

        val samples = (1..5).map {
            val startedAt = System.nanoTime()
            process.evaluate("40 + 2")
            (System.nanoTime() - startedAt) / 1_000_000
        }.sorted()

        assertTrue(samples[2] <= 100, "median warm round trip was ${samples[2]} ms, budget is 100 ms: $samples")
    }

    @Test
    fun `two sessions do not share output streams`() {
        // In-process sessions fight over System.out; separate processes must not.
        ProcessSession().use { other ->
            other.start()
            val path = File(System.getProperty("java.io.tmpdir"), "ktsidle-streams.kts").absolutePath
            val results = arrayOfNulls<ExecutionResult>(2)
            val threads = listOf(
                Thread { results[0] = process.executeScript("""println("from first"); Thread.sleep(120)""", path) },
                Thread { results[1] = other.executeScript("""println("from second"); Thread.sleep(120)""", path) }
            )
            threads.forEach { it.start() }
            threads.forEach { it.join(60_000) }

            assertEquals("from first", results[0]!!.stdout.trim())
            assertEquals("from second", results[1]!!.stdout.trim())
        }
    }

    @Test
    fun `repeated open and close leaves no live children`() {
        val alive = mutableListOf<Long>()
        repeat(3) {
            val extra = ProcessSession()
            extra.start()
            extra.executeScript(
                """println("cycle")""",
                File(System.getProperty("java.io.tmpdir"), "ktsidle-cycle.kts").absolutePath
            )
            val pid = extra.childPid
            extra.close()
            if (pid != null && isAlive(pid)) alive += pid
        }

        assertTrue(alive.isEmpty(), "children still alive after close: $alive")
    }

    /**
     * ADR-0042, as amended by ADR-0046 §7. The frame ceiling used to be hit by the response
     * itself: the child threw, the parent read it as a broken pipe and killed the session,
     * and the window said "通信中断" — losing every byte of a run whose only fault was
     * printing too much.
     *
     * Since output streams, the cap is enforced on the way out: what was sent is kept, and
     * the rest is dropped with one line saying so. The tail is what is lost now, which is
     * why folding (ADR-0046 §6) takes over "show me the end" for everything that fits.
     */
    @Test
    fun `an oversized output is truncated and announced instead of killing the session`() {
        val result = process.evaluate("""print("x".repeat(9 * 1024 * 1024))""")

        val bytes = result.stdout.toByteArray(Charsets.UTF_8).size
        assertTrue(result.stdout.startsWith("x"), "the head has to survive: ${result.stdout.take(40)}")
        assertTrue(result.stdout.contains("已省略后续"), "the marker must say what happened")
        assertTrue(bytes <= Capture.MAX_STREAM_BYTES + 256, "the answer still outgrew the cap: $bytes bytes")
        assertTrue(bytes > Capture.MAX_STREAM_BYTES / 2, "the stream was cut far short of the cap: $bytes bytes")
        assertNotNull(process.childPid, "the session must survive its own output")
    }

    /**
     * ADR-0046: output arrives while the script is still running. The proof is a chunk that
     * lands while the script is still asleep, not a chunk list that happens to be complete
     * at the end.
     */
    @Test
    fun `output is delivered while the script is still running`() {
        val chunks = CopyOnWriteArrayList<Pair<OutputChannel, String>>()
        val firstChunk = CountDownLatch(1)
        var result: ExecutionResult? = null
        val worker = Thread {
            result = process.executeScript(
                source = """println("first"); Thread.sleep(2000); println("second")""",
                path = File(System.getProperty("java.io.tmpdir"), "ktsidle-streaming.kts").absolutePath,
                streams = RunStreams(output = { channel, text ->
                    chunks += channel to text
                    if ("first" in text) firstChunk.countDown()
                })
            )
        }
        worker.start()

        assertTrue(firstChunk.await(90, TimeUnit.SECONDS), "no chunk arrived at all")
        assertTrue(worker.isAlive, "the first chunk only arrived after the script had finished")
        worker.join(90_000)

        assertEquals("", result!!.stdout, "a streaming run must not also return the text")
        // The child prints with the platform line separator, as it always has.
        assertEquals(listOf("first\n", "second\n"), chunks.map { it.second.replace("\r", "") })
    }

    /** Two writers, one wire: the order the script wrote in is the order the console sees. */
    @Test
    fun `stdout and stderr keep the order the script wrote them`() {
        val chunks = CopyOnWriteArrayList<String>()

        process.executeScript(
            source = """println("a"); System.err.println("b"); println("c"); System.err.println("d")""",
            path = File(System.getProperty("java.io.tmpdir"), "ktsidle-interleave.kts").absolutePath,
            streams = RunStreams(output = { _, text -> chunks += text })
        )

        assertEquals(listOf("a\n", "b\n", "c\n", "d\n"), chunks.map { it.replace("\r", "") })
    }

    /** Streaming must not cost the answer: the value still rides on the terminating frame. */
    @Test
    fun `a streaming evaluation still reports its value`() {
        val see = StringBuilder()

        val result = process.evaluate("1 + 1", streams = RunStreams(output = { _, text -> see.append(text) }))

        assertEquals("2", result.value)
        assertEquals("", result.stdout)
    }

    // ---- ADR-0046 §5: the script can ask while it runs ----------------------

    /**
     * The whole point of the handshake: `readLine()` does not return v0.1's empty string, it
     * waits until the window answers. The proof is that inside the answer the greeting has
     * not been printed yet — the script is parked on us.
     */
    @Test
    fun `a script that reads a line waits for the window to answer`() {
        val asked = CountDownLatch(1)
        val prompts = CopyOnWriteArrayList<String?>()
        val chunks = CopyOnWriteArrayList<String>()
        var seenWhileAsking: List<String> = emptyList()
        var result: ExecutionResult? = null

        val worker = Thread {
            result = process.executeScript(
                source = """println("hello, " + readLine())""",
                path = File(System.getProperty("java.io.tmpdir"), "ktsidle-stdin-answer.kts").absolutePath,
                streams = RunStreams(
                    output = { _, text -> chunks += text },
                    input = { prompt ->
                        seenWhileAsking = chunks.toList()
                        prompts += prompt
                        asked.countDown()
                        InputLine("ada")
                    }
                )
            )
        }
        worker.start()
        assertTrue(asked.await(90, TimeUnit.SECONDS), "the read request never reached the window")
        worker.join(90_000)

        assertEquals(listOf<String?>(null), prompts.toList(), "readLine() knows no prompt to pass along")
        assertTrue(seenWhileAsking.isEmpty(), "the run printed before it was answered: $seenWhileAsking")
        // The greeting is printed by `println`, so it arrives as one chunk with its newline.
        assertEquals(listOf("hello, ada\n"), chunks.map { it.replace("\r", "") })
        assertEquals("", result!!.stdout, "a streaming run must not also return the text")
    }

    /** End of input is a value, not an exception and not a hang: `readLine()` returns null. */
    @Test
    fun `end of input makes readLine return null`() {
        val output = CopyOnWriteArrayList<String>()

        process.executeScript(
            source = """val line = readLine(); println(if (line == null) "null" else line)""",
            path = File(System.getProperty("java.io.tmpdir"), "ktsidle-stdin-eof.kts").absolutePath,
            streams = RunStreams(
                output = { _, text -> output += text },
                input = { InputLine.EOF }
            )
        )

        assertEquals(listOf("null\n"), output.map { it.replace("\r", "") })
    }

    /**
     * `Ctrl+F5` still means what it meant (ADR-0037): the text the run was given is consumed
     * first, and only then does the window get asked. Two preset lines, three reads.
     */
    @Test
    fun `preset lines are handed over before the window is asked`() {
        val asked = CopyOnWriteArrayList<String?>()
        val output = CopyOnWriteArrayList<String>()

        process.executeScript(
            source = """println(readLine() + "|" + readLine() + "|" + readLine())""",
            path = File(System.getProperty("java.io.tmpdir"), "ktsidle-stdin-preset.kts").absolutePath,
            stdin = "one\ntwo\n",
            streams = RunStreams(
                output = { _, text -> output += text },
                input = { prompt ->
                    asked += prompt
                    InputLine("three")
                }
            )
        )

        assertEquals(listOf("one|two|three\n"), output.map { it.replace("\r", "") })
        assertEquals(1, asked.size, "the window was asked ${asked.size} times for one leftover line")
    }

    @Test
    fun `preset lines reach the script as they were written`() {
        val output = CopyOnWriteArrayList<String>()

        process.executeScript(
            source = """println(readLine() + "|" + readLine())""",
            path = File(System.getProperty("java.io.tmpdir"), "ktsidle-stdin-preset-text.kts").absolutePath,
            stdin = "one\ntwo\n",
            streams = RunStreams(output = { _, text -> output += text })
        )

        assertEquals(listOf("one|two\n"), output.map { it.replace("\r", "") })
    }

    /**
     * ADR-0027 kept Stop able to end a hung request; a script parked on `readLine()` is the
     * hung request's newest shape, so Stop must not inherit the wait. The window ends the
     * input first (that is `ConsoleInput.end()`), which is what [InputLine.EOF] stands for here.
     */
    @Test
    fun `stop is not blocked by a script waiting for input`() {
        val asked = CountDownLatch(1)
        val release = CountDownLatch(1)

        val worker = Thread {
            runCatching {
                process.executeScript(
                    source = """readLine(); println("after")""",
                    path = File(System.getProperty("java.io.tmpdir"), "ktsidle-stdin-stop.kts").absolutePath,
                    streams = RunStreams(
                        output = { _, _ -> },
                        input = { _ ->
                            asked.countDown()
                            release.await()
                            InputLine.EOF
                        }
                    )
                )
            }
        }
        worker.start()

        assertTrue(asked.await(90, TimeUnit.SECONDS), "the read request never arrived")

        val startedAt = System.nanoTime()
        process.stop()
        val stopMillis = (System.nanoTime() - startedAt) / 1_000_000

        assertTrue(stopMillis < 1_000, "Stop waited for an answer it did not need: $stopMillis ms")
        assertTrue(worker.isAlive, "the script had already finished, so this proves nothing")

        release.countDown()
        worker.join(90_000)
        assertTrue(!worker.isAlive, "the run never came back after Stop")
    }

    private fun isAlive(pid: Long): Boolean =
        ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    @Test
    fun `a thread left behind by a finished run cannot steal the next run's input`() {
        val path = File(System.getProperty("java.io.tmpdir"), "ktsidle-stale-stdin.kts").absolutePath
        val lingering = """
            val held = System.`in`
            Thread {
                Thread.sleep(250)
                println("stale=" + held.bufferedReader().readLine())
            }.apply { isDaemon = true; start() }
            println("started")
        """.trimIndent()
        val first = process.executeScript(lingering, path)
        assertEquals("started", first.stdout.trim())

        val answers = ArrayDeque(listOf("for-new"))
        val input = InputSource { answers.removeFirstOrNull()?.let { InputLine(it) } ?: InputLine.EOF }
        val second = process.executeScript(
            "Thread.sleep(600)\nprintln(\"new=\" + readLine())",
            path,
            streams = RunStreams(input = input)
        )

        assertTrue(second.stdout.contains("new=for-new"), "the late thread must not take the new run's answer: ${second.stdout}")
    }

}
