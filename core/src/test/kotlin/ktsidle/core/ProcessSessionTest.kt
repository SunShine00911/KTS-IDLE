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

    @Test
    fun `cold start stays inside the ticket budget`() {
        // Spike measured 4.4 s on this machine; the budget leaves room for a busy CI box.
        assertTrue(
            process.startupMillis in 1..8_000,
            "cold start took ${process.startupMillis} ms, budget is 8 s"
        )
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
                output = { channel, text ->
                    chunks += channel to text
                    if ("first" in text) firstChunk.countDown()
                }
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
            output = { _, text -> chunks += text }
        )

        assertEquals(listOf("a\n", "b\n", "c\n", "d\n"), chunks.map { it.replace("\r", "") })
    }

    /** Streaming must not cost the answer: the value still rides on the terminating frame. */
    @Test
    fun `a streaming evaluation still reports its value`() {
        val see = StringBuilder()

        val result = process.evaluate("1 + 1", output = { _, text -> see.append(text) })

        assertEquals("2", result.value)
        assertEquals("", result.stdout)
    }

    private fun isAlive(pid: Long): Boolean =
        ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
}
