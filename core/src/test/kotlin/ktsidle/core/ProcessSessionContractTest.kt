package ktsidle.core

import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * The shared contract (ADR-0023) over the process boundary, with **one** child for the whole
 * class (ADR-0035).
 *
 * Why a separate class: `reset()` is the isolation boundary the contract itself talks about,
 * and it is still called before every case here. A fresh child per case bought nothing extra
 * and cost ~4.3 s of compiler warm-up each — 95 s of the 310 s the combined class used to take.
 *
 * What deliberately did *not* move: anything that asserts process identity or lifetime (the
 * cold-start budget, `close()` terminating the child, a context change spawning a replacement).
 * Those stay in [ProcessSessionTest], where a fresh child per case *is* the subject.
 *
 * `PER_CLASS` is what allows a non-static `@BeforeAll`: the child has to outlive every case,
 * so it cannot live in a per-method instance field.
 */
@Tag("process")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ProcessSessionContractTest : SessionContract {

    private val process = ProcessSession()

    override val session: KtsSession get() = process

    @BeforeAll
    fun open() = process.start()

    /**
     * Restores the precondition every case in the contract was written against: bound to
     * [contractPath], holding no variables.
     *
     * A fresh child per case got this for free. On a shared one the *context* survives
     * `reset()` — that is exactly what ADR-0024 promises — so a case that switched documents
     * would hand the next case a reset notice it never caused, and the contract's "a warm-up
     * must not announce a reset" would fail for the wrong reason. It failed exactly once
     * before this method existed, which is why it is a comment and not a footnote.
     *
     * The rebind costs a spawn only after the two cases that switch documents; every other
     * case matches and pays one request.
     */
    @BeforeEach
    fun restorePrecondition() {
        process.executeScript("Unit", contractPath)
        process.reset()
    }

    /**
     * Ticket v6-01 §5: completion is a keystroke, so it must not flip the window into
     * "运行中…" or touch what the session holds. The state assertion is the one the status bar
     * reads; the variable read is the one the next Run would see.
     */
    @Test
    fun `completion leaves the state and the variables alone`() {
        process.executeScript("val greeting = \"hi\"", contractPath)

        val names = process.complete("greeting")

        assertEquals(SessionState.Ready, process.state)
        assertTrue("length" in names, "members of a String must include length: $names")
        assertEquals("hi", process.evaluate("greeting").value)
    }

    /** Same reflection, one line: a Kotlin function keeps its parameter names across the wire. */
    @Test
    fun `a call tip crosses the process boundary with parameter names`() {
        process.executeScript("fun greet(name: String) = name", contractPath)

        val tip = process.callTip("greet")

        assertTrue(tip != null && "name: String" in tip, "expected a named parameter, got $tip")
    }

    /**
     * A run holds `requestLock` for its whole life, `while (true)` included. Completion uses
     * `tryLock`, so a keystroke during a run answers *empty now* instead of queueing a thread
     * that would wait for a script that may never end.
     */
    @Test
    fun `completion during a run answers empty without waiting`() {
        val running = Thread { runCatching { process.executeScript("Thread.sleep(3000)", contractPath) } }
        running.start()
        val deadline = System.nanoTime() + 2_000_000_000
        while (process.state != SessionState.Busy && System.nanoTime() < deadline) Thread.sleep(10)

        val started = System.nanoTime()
        val names = process.complete("")
        val elapsed = (System.nanoTime() - started) / 1_000_000

        assertTrue(names.isEmpty(), "a busy session must not answer: $names")
        assertTrue(elapsed < 1000, "completion waited ${elapsed}ms for the run")
        running.join(10_000)
    }

    @AfterAll
    fun close() = process.close()
}
