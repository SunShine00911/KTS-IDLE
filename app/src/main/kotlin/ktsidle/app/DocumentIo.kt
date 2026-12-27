package ktsidle.app

import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

/**
 * Runs file IO off the Swing event thread and hands the result back to it (ADR-0058).
 *
 * One single-thread executor (`kts-io`), deliberately not the one script runs use: that
 * thread blocks inside a run and inside `readLine()`, and a save must never wait for a
 * script to finish. Work bodies must be pure IO over snapshots — they run on the worker
 * thread and must not touch Swing components or panel fields.
 *
 * Completion is delivered through [runOnEdt] so the window is only ever touched on the
 * event thread. A task that finishes inline on the thread that called [submit] — the
 * `direct` executor tests pass — delivers inline instead, which is what keeps the existing
 * synchronous test assertions true without rewriting them.
 */
class DocumentIo(
    private val io: Executor = defaultIoExecutor()
) {

    private val inFlight = AtomicInteger(0)

    /** True when no submitted job is queued, running, or waiting to deliver its callback. */
    fun isIdle(): Boolean = inFlight.get() == 0

    /**
     * Schedules [work] on the IO thread and delivers its outcome to [onDone] on the event
     * thread. A failure to even schedule the task (executor shut down) is delivered as a
     * failed result instead of being dropped. An exception that escapes after the task has
     * started — an inline executor rethrowing the callback's own failure — is rethrown:
     * delivering it as a scheduling failure would run [onDone] a second time.
     */
    fun <T> submit(work: () -> T, onDone: (Result<T>) -> Unit) {
        val caller = Thread.currentThread()
        val started = AtomicBoolean(false)
        inFlight.incrementAndGet()
        val deliver: (Result<T>) -> Unit = { outcome ->
            try {
                onDone(outcome)
            } finally {
                inFlight.decrementAndGet()
            }
        }
        try {
            io.execute {
                started.set(true)
                val outcome = runCatching(work)
                if (Thread.currentThread() === caller) deliver(outcome) else runOnEdt { deliver(outcome) }
            }
        } catch (failed: Throwable) {
            // ADR-0073: also an Error from the executor. Catching only RuntimeException left
            // the in-flight count stuck after an AssertionError, so the window looked busy forever.
            if (started.get()) throw failed
            if (SwingUtilities.isEventDispatchThread()) deliver(Result.failure(failed))
            else runOnEdt { deliver(Result.failure(failed)) }
        }
    }

    companion object {
        fun defaultIoExecutor(): Executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "kts-io").apply { isDaemon = true }
        }
    }
}
