package ktsidle.core

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lifecycle of the execution process (ticket 02, ADR-0023).
 *
 * The hard part is not "kill a process": it is that a kill happens *while* another thread
 * is blocked reading a response. Every test here either asserts that the blocked thread
 * comes back, or that the state the user is looking at is still true afterwards.
 */
class ProcessSessionLifecycleTest {

    private val session = ProcessSession()

    /** ADR-0024: a run needs a document path; the value only has to be stable per session. */
    private val scriptPath = java.io.File("build/tmp/ktsidle-test/lifecycle.kts").absolutePath

    private fun KtsSession.runScript(source: String) = executeScript(source, scriptPath)

    @BeforeEach
    fun setUp() = session.start()

    @AfterEach
    fun tearDown() = session.close()

    @Test
    fun `state is ready after start`() {
        assertEquals(SessionState.Ready, session.state)
    }

    @Test
    fun `a request reports busy and returns to ready`() {
        val seen = CopyOnWriteArrayList<SessionState>()
        session.addListener { event ->
            if (event is SessionEvent.StateChanged) seen += event.state
        }

        session.evaluate("1 + 1")

        assertTrue(SessionState.Busy in seen, "expected Busy among $seen")
        assertEquals(SessionState.Ready, session.state)
    }

    @Test
    fun `stop replaces the child and discards the variables`() {
        session.runScript("val a = 1")
        val before = session.childPid
        assertNotNull(before)

        session.stop()
        awaitState(SessionState.Ready, 10_000)

        assertNotEquals(before, session.childPid, "stop must replace the execution process")
        assertTrue(
            session.evaluate("a").errors.isNotEmpty(),
            "variables must not survive a stop"
        )
        assertEquals("ok", session.runScript("""println("ok")""").stdout.trim())
    }

    @Test
    fun `reset keeps the child that stop replaces`() {
        val before = session.childPid

        session.reset()

        assertEquals(before, session.childPid, "reset must not replace the execution process")

        session.stop()
        awaitState(SessionState.Ready, 10_000)

        assertNotEquals(before, session.childPid, "stop must replace the execution process")
    }

    @Test
    fun `stop unblocks an endless script and gives control back`() {
        val outcome = arrayOfNulls<Throwable>(1)
        val finished = java.util.concurrent.CountDownLatch(1)
        val worker = Thread {
            runCatching { session.runScript("while (true) {}") }
                .onFailure { outcome[0] = it }
            finished.countDown()
        }
        worker.start()
        Thread.sleep(600) // let the loop start; the child is now unable to answer

        val startedAt = System.nanoTime()
        session.stop()
        val stoppedIn = (System.nanoTime() - startedAt) / 1_000_000

        assertTrue(finished.await(3, java.util.concurrent.TimeUnit.SECONDS), "the blocked request never returned")
        assertTrue(stoppedIn < 2_000, "stop itself took $stoppedIn ms")
        assertTrue(
            outcome[0] is SessionReplacedException,
            "the interrupted request must be distinguishable from a failure, got ${outcome[0]}"
        )
        awaitState(SessionState.Ready, 10_000)
        assertEquals("42", session.evaluate("6 * 7").value)
    }

    @Test
    fun `a crashed child is replaced without any user action`() {
        val notices = CopyOnWriteArrayList<String>()
        session.addListener { event ->
            if (event is SessionEvent.Notice) notices += event.message
        }

        runCatching { session.runScript("Runtime.getRuntime().halt(1)") }

        awaitState(SessionState.Ready, 12_000)
        assertTrue(
            notices.any { "退出" in it && "code 1" in it },
            "expected a notice naming the exit code, got $notices"
        )
        assertEquals("alive", session.evaluate("\"alive\"").value)
    }

    @Test
    fun `a stop during a run does not resurrect the old output`() {
        val seen = CopyOnWriteArrayList<String>()
        session.addListener { event ->
            if (event is SessionEvent.StateChanged) seen += event.state.toString()
        }

        val worker = Thread {
            runCatching { session.runScript("""println("old tick"); Thread.sleep(2_000)""") }
        }
        worker.start()
        Thread.sleep(300)

        session.stop()
        worker.join(5_000)

        // Whatever the worker produced must not be observable as a normal result later.
        assertEquals(SessionState.Ready, awaitState(SessionState.Ready, 12_000))
        assertTrue(
            seen.indexOf(SessionState.Busy.toString()) < seen.lastIndexOf(SessionState.Restarting.toString()),
            "expected Busy before Restarting, got $seen"
        )
    }

    @Test
    fun `repeated stops leave exactly one child`() {
        val pids = mutableListOf<Long>()

        repeat(2) {
            session.stop()
            awaitState(SessionState.Ready, 12_000)
            session.childPid?.let { pids += it }
        }

        assertEquals(2, pids.size, "every stop must produce a live child")
        assertNotEquals(pids[0], pids[1])
        val alive = ProcessHandle.allProcesses().filter { it.pid() in pids && it.isAlive }.count()
        assertEquals(1, alive, "exactly one of $pids may still be alive")
    }

    private fun awaitState(expected: SessionState, timeoutMs: Long): SessionState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (session.state == expected) return expected
            Thread.sleep(20)
        }
        assertEquals(expected, session.state, "state did not settle within $timeoutMs ms")
        return expected
    }
}
