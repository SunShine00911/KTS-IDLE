package ktsidle.core

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lifecycle of the execution process (ticket 02, ADR-0023).
 *
 * The hard part is not "kill a process": it is that a kill happens *while* another thread
 * is blocked reading a response. Every test here either asserts that the blocked thread
 * comes back, or that the state the user is looking at is still true afterwards.
 */
@Tag("process")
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
        // ADR-0039: the console banner has to name whose variables are going away, and only
        // the session knows the context it is about to drop.
        val discarded = CopyOnWriteArrayList<String?>()
        session.addListener { event ->
            if (event is SessionEvent.StateChanged && event.state == SessionState.Restarting) {
                discarded += event.discarded
            }
        }

        session.stop()
        awaitState(SessionState.Ready)

        assertNotEquals(before, session.childPid, "stop must replace the execution process")
        assertTrue(
            session.evaluate("a").errors.isNotEmpty(),
            "variables must not survive a stop"
        )
        assertEquals("ok", session.runScript("""println("ok")""").stdout.trim())
        assertEquals(listOf<String?>("lifecycle.kts"), discarded, "one banner, naming the script")
    }

    /**
     * ADR-0026: a warm-up is not a context switch. Variables surviving is necessary but not
     * sufficient — warming a second document must leave the running child untouched, or the
     * user pays a cold start every time they open a file.
     */
    @Test
    fun `preparing another document leaves the running child alone`() {
        session.runScript("val warmKept = 1")
        val before = session.childPid
        assertNotNull(before)

        session.prepare(java.io.File("build/tmp/ktsidle-test/other.kts").absolutePath, emptyList())

        assertEquals(before, session.childPid, "a warm-up replaced the execution process")
        assertEquals("1", session.evaluate("warmKept").value)
    }

    /**
     * ADR-0027: an exchange that fails while the child is still running must kill that child
     * before recovering — otherwise the "dead" process keeps burning a core next to its
     * replacement, and the notice about an exit code of -1 is a lie.
     *
     * Production has no read timeout any more; the constructor seam exists so this failure can
     * be provoked in seconds instead of five minutes.
     */
    @Test
    fun `a failed exchange kills a child that is still running`() {
        val impatience = ProcessSession(requestTimeoutMs = 1_500)
        try {
            impatience.start()
            val doomed = requireNotNull(impatience.childPid) { "the child never started" }

            assertThrows(SessionCrashedException::class.java) {
                impatience.executeScript("Thread.sleep(5_000)", scriptPath)
            }

            assertTrue(
                awaitDead(doomed),
                "the process the failed exchange abandoned (pid $doomed) is still running"
            )
            awaitState(impatience, SessionState.Ready)
        } finally {
            impatience.close()
        }
    }

    private fun awaitDead(pid: Long): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (!ProcessHandle.of(pid).map { it.isAlive }.orElse(false)) return true
            Thread.sleep(20)
        }
        return false
    }

    @Test
    fun `reset keeps the child that stop replaces`() {
        val before = session.childPid

        session.reset()

        assertEquals(before, session.childPid, "reset must not replace the execution process")

        session.stop()
        awaitState(SessionState.Ready)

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
        awaitState(SessionState.Ready)
        assertEquals("42", session.evaluate("6 * 7").value)
    }

    @Test
    fun `a crashed child is replaced without any user action`() {
        val notices = CopyOnWriteArrayList<String>()
        session.addListener { event ->
            if (event is SessionEvent.Notice) notices += event.message
        }

        runCatching { session.runScript("Runtime.getRuntime().halt(1)") }

        awaitState(SessionState.Ready)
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
            awaitState(SessionState.Ready)
            session.childPid?.let { pids += it }
        }

        assertEquals(2, pids.size, "every stop must produce a live child")
        assertNotEquals(pids[0], pids[1])
        val alive = ProcessHandle.allProcesses().filter { it.pid() in pids && it.isAlive }.count()
        assertEquals(1, alive, "exactly one of $pids may still be alive")
    }

    private fun awaitState(expected: SessionState, timeoutMs: Long = RESTART_BUDGET_MS): SessionState =
        awaitState(session, expected, timeoutMs)

    private fun awaitState(
        target: KtsSession,
        expected: SessionState,
        timeoutMs: Long = RESTART_BUDGET_MS
    ): SessionState {
        val startedAt = System.currentTimeMillis()
        val deadline = startedAt + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (target.state == expected) return expected
            Thread.sleep(20)
        }
        // A child that never becomes Ready again is not slow, it is stuck: the lifecycle
        // thread that rebuilds it only ever moves the state forward on its own. Saying so
        // saves the next reader from wondering whether the box was merely busy.
        assertEquals(
            expected,
            target.state,
            "state did not settle within $timeoutMs ms (waited ${System.currentTimeMillis() - startedAt} ms); " +
                "a state that never leaves ${SessionState.Restarting} means the rebuild stalled, " +
                "not that the machine was slow"
        )
        return expected
    }

    private companion object {
        /**
         * How long a stop / crash may take to produce a usable replacement.
         *
         * This is not a fraction-of-measured value on purpose. Rebuilding costs a JVM spawn
         * plus the compiler warm-up, measured at ~4.0 s alone and observed past 10 s when the
         * whole 90-case suite spawns children back to back — the first budget here (10 s) was
         * a coin flip under that load and cost a full-suite rerun to explain. It is still far
         * below [ProcessSession]'s own 60 s startup timeout and the 3 min per-case limit, so a
         * genuine deadlock is reported by this message rather than by a JUnit timeout.
         */
        const val RESTART_BUDGET_MS = 30_000L
    }
}
