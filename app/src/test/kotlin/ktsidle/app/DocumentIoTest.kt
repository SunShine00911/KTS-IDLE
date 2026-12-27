package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import javax.swing.SwingUtilities

class DocumentIoTest {

    @Test
    fun `a direct executor delivers inline and on the calling event thread`() {
        val seenEdt = mutableListOf<Boolean>()
        val outcome = mutableListOf<Result<Int>>()

        SwingUtilities.invokeAndWait {
            DocumentIo(Executor { it.run() }).submit({ 7 + 1 }) {
                seenEdt += SwingUtilities.isEventDispatchThread()
                outcome += it
            }
        }

        assertEquals(listOf(true), seenEdt)
        assertEquals(8, outcome.single().getOrThrow())
    }

    @Test
    fun `the default executor runs work off the event thread and delivers back on it`() {
        val done = CountDownLatch(1)
        var workerWasEdt = true
        var deliveredWasEdt = false
        var value = 0

        DocumentIo().submit({
            workerWasEdt = SwingUtilities.isEventDispatchThread()
            10 + 5
        }) { result ->
            deliveredWasEdt = SwingUtilities.isEventDispatchThread()
            value = result.getOrThrow()
            done.countDown()
        }

        assertTrue(done.await(5, TimeUnit.SECONDS), "completion did not arrive")
        assertFalse(workerWasEdt, "file IO must not run on the event thread")
        assertTrue(deliveredWasEdt, "the completion must be delivered on the event thread")
        assertEquals(15, value)
    }

    @Test
    fun `tasks run in submission order on the single io thread`() {
        val order = mutableListOf<Int>()
        val done = CountDownLatch(3)
        val io = DocumentIo()

        for (n in 1..3) {
            io.submit({ order += n }) { done.countDown() }
        }

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(listOf(1, 2, 3), order)
    }

    @Test
    fun `a throwing work body becomes a failed result on the event thread`() {
        val seen = mutableListOf<Result<Int>>()
        var deliveredOnEdt = false
        val done = CountDownLatch(1)

        DocumentIo().submit({ throw IllegalStateException("disk on fire") }) { result ->
            deliveredOnEdt = SwingUtilities.isEventDispatchThread()
            seen += result
            done.countDown()
        }

        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertTrue(seen.single().isFailure)
        assertEquals("disk on fire", seen.single().exceptionOrNull()?.message)
        assertTrue(deliveredOnEdt, "failure must be delivered on the event thread too")
    }

    @Test
    fun `a rejected submission still reports a failure on the event thread`() {
        val manual = ManualExecutor().apply { rejectAll() }
        var delivered: Result<Int>? = null

        SwingUtilities.invokeAndWait {
            DocumentIo(manual).submit({ 1 }) { delivered = it }
        }

        assertTrue(delivered?.isFailure == true, "rejection must not be swallowed")
        assertEquals(0, manual.pending())
    }

    /** ADR-0073: a submitter that throws an Error used to leave the in-flight count stuck. */
    @Test
    fun `an executor that throws an error still releases the in flight count`() {
        val failure = AssertionError("executor is broken")
        val io = DocumentIo(Executor { throw failure })
        var delivered: Result<Int>? = null

        SwingUtilities.invokeAndWait {
            io.submit({ 1 }) { delivered = it }
        }

        assertTrue(delivered?.isFailure == true, "an Error from the executor must still deliver a failure")
        assertEquals(failure, delivered?.exceptionOrNull())
        assertTrue(io.isIdle(), "the in flight count must fall back after the failure is delivered")
    }

    /** ADR-0073: a callback's own failure after the task started must not be delivered again. */
    @Test
    fun `an error thrown by the callback after the task started is rethrown once`() {
        val io = DocumentIo(Executor { it.run() })
        val error = AssertionError("callback failed")
        var calls = 0
        var thrown: Throwable? = null

        SwingUtilities.invokeAndWait {
            thrown = runCatching {
                io.submit({ 1 }) {
                    calls++
                    if (calls == 1) throw error
                }
            }.exceptionOrNull()
        }

        assertEquals(error, thrown, "the callback failure must surface, not be redelivered")
        assertEquals(1, calls, "the callback must run once")
        assertTrue(io.isIdle(), "the in flight count must fall back after the callback failed")
    }

    @Test
    fun `is idle only after the completion has been delivered`() {
        val manual = ManualExecutor()
        val io = DocumentIo(manual)
        var idleInCallback = true
        var seen = false

        io.submit({ 1 }) {
            idleInCallback = io.isIdle()
            seen = true
        }

        assertFalse(io.isIdle(), "queued work counts as in flight")
        SwingUtilities.invokeAndWait { manual.runNext() }
        assertTrue(seen)
        assertFalse(idleInCallback, "still in flight while the completion is running")
        assertTrue(io.isIdle())
    }

    @Test
    fun `a manual executor queues until the test runs it`() {
        val manual = ManualExecutor()
        val seen = mutableListOf<String>()

        DocumentIo(manual).submit({ seen += "work" }) { seen += "delivered" }

        assertEquals(1, manual.pending())
        assertTrue(seen.isEmpty(), "nothing may run before the test advances the executor")
        SwingUtilities.invokeAndWait { manual.runNext() }
        assertEquals(listOf("work", "delivered"), seen)
        assertEquals(0, manual.pending())
    }
}
