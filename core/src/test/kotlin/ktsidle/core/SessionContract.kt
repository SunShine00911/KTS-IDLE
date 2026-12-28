package ktsidle.core

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test

/**
 * The behaviour every [KtsSession] must show, regardless of where it runs (ADR-0023).
 *
 * Both implementations are expected to pass this set: the in-process one (kept as a test
 * double) and the execution process. When they diverge, one of them is lying; when a
 * Kotlin upgrade changes REPL behaviour, this is where it should surface first.
 */
interface SessionContract {

    val session: KtsSession

    /**
     * One stable document for every run in this suite; `__FILE__` tests read it back.
     *
     * A property rather than a private helper because the process implementation has to
     * restore it as a *precondition* between cases (ADR-0035): `reset()` deliberately keeps
     * the run context (ADR-0024), so a case that switches documents would otherwise hand the
     * next case a session bound to the wrong file.
     */
    val contractPath: String
        get() = File(System.getProperty("java.io.tmpdir"), "ktsidle-contract.kts").absolutePath

    private fun otherDocumentPath(): String =
        File(System.getProperty("java.io.tmpdir"), "ktsidle-contract-other.kts").absolutePath

    private fun KtsSession.runInContract(
        source: String,
        args: List<String> = emptyList(),
        stdin: String = ""
    ): ExecutionResult = executeScript(source, contractPath, args, stdin)

    @Test
    fun `contract - script output is returned`() {
        val result = session.runInContract("""println("hello from the contract")""")

        assertEquals("hello from the contract", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }

    @Test
    fun `contract - runtime exception becomes a diagnostic`() {
        val result = session.runInContract("""throw IllegalStateException("contract boom")""")

        assertTrue(
            result.errors.any { "contract boom" in it.message },
            "expected a diagnostic describing the failure, got ${result.errors}"
        )
    }

    @Test
    fun `contract - compile error keeps the user line number`() {
        val result = session.runInContract("""val x: Int = "not an int"""")

        val diagnostic = result.errors.firstOrNull { "type mismatch" in it.message.lowercase() }
        assertNotNull(diagnostic, "expected a type mismatch diagnostic, got ${result.errors}")
        assertEquals(1, diagnostic!!.line)
    }

    /**
     * Ticket 04: the console's first line is the exception type, and the frames underneath it
     * must be the ones a user can act on. Compiler plumbing (`kotlin.script.*` and friends) is
     * the core's problem, not the reader's, so it is dropped here rather than in the UI.
     */
    @Test
    fun `contract - a runtime failure names its type and keeps only actionable frames`() {
        val result = session.runInContract(
            """fun contractKaboom(): Int { throw IllegalStateException("contract kaboom") }; contractKaboom()"""
        )

        val diagnostic = result.errors.single()
        assertEquals("IllegalStateException: contract kaboom", diagnostic.message)
        assertTrue(diagnostic.frames.any { it.isUserCode && it.line == 1 }, "no user frame: ${diagnostic.frames}")
        assertTrue(
            diagnostic.frames.none {
                it.className.startsWith("kotlin.") ||
                    it.className.startsWith("java.") ||
                    it.className.startsWith("ktsidle.")
            },
            "internal frames leaked: ${diagnostic.frames}"
        )
    }

    /** A failure thrown deep inside the JDK still has to point at the line that called it. */
    @Test
    fun `contract - a library failure still points at the calling line`() {
        val result = session.runInContract("listOf(1).get(3)")

        val diagnostic = result.errors.single()
        assertTrue("IndexOutOfBoundsException" in diagnostic.message, diagnostic.message)
        assertTrue(diagnostic.frames.any { it.isUserCode && it.line == 1 }, "no user frame: ${diagnostic.frames}")
    }

    /** Carried across the process boundary by the protocol (ADR-0023); the UI jumps by it. */
    @Test
    fun `contract - diagnostics remember which document ran`() {
        // Under java.io.tmpdir so the parent exists on every platform: since ADR-0072 the
        // child is spawned in the document's folder, and a made-up "/tmp" maps to a missing
        // directory on Windows CI.
        val remembered = File(System.getProperty("java.io.tmpdir"), "contract-remembered.kts").absolutePath
        val result = session.executeScript("""val x: Int = "nope"""", path = remembered)

        assertEquals(remembered, result.errors.first().path)
    }

    /**
     * Ticket 07: `__FILE__` names the document that ran, not a placeholder. This is the
     * regression point for S5 — relative-path reads depend on it.
     */
    @Test
    fun `contract - file is the document that ran`() {
        val result = session.runInContract("println(__FILE__)")

        assertEquals(contractPath, result.stdout.trim())
    }

    /** Ticket 07: arguments reach the script; the default is an empty array, not null. */
    @Test
    fun `contract - args reach the script`() {
        val none = session.runInContract("println(args.size)")
        assertEquals("0", none.stdout.trim())

        val two = session.runInContract(
            """println(args.size); println(args.joinToString("|"))""",
            listOf("a", "b")
        )
        assertEquals(listOf("2", "a|b"), two.stdout.trim().lines())
    }

    /**
     * Ticket 07: an unsaved document has no context. The core refuses instead of inventing
     * a path — a made-up `__FILE__` silently points relative reads at the wrong directory.
     */
    @Test
    fun `contract - running without a document is refused`() {
        assertThrows(MissingRunContextException::class.java) {
            session.executeScript("println(1)")
        }
    }

    /** Ticket 07: a different document replaces the context, and the variables go with it. */
    @Test
    fun `contract - a different document resets the session`() {
        session.runInContract("val contractCtx = 1")

        session.executeScript("val otherDocument = 2", otherDocumentPath())

        assertTrue(
            session.evaluate("contractCtx").errors.isNotEmpty(),
            "variables from the previous document must be gone"
        )
    }

    /**
     * ADR-0026: warming the process for another document is a performance hint, not a context
     * switch. Opening or saving a file must never cost the user the variables they just built —
     * only a Run may do that, and a Run says so in the console.
     */
    @Test
    fun `contract - warming another document keeps the session`() {
        val notices = CopyOnWriteArrayList<String>()
        session.addListener { event -> if (event is SessionEvent.Notice) notices += event.message }

        session.runInContract("val contractWarm = 1")
        session.prepare(otherDocumentPath(), emptyList())

        assertEquals("1", session.evaluate("contractWarm").value, "a warm-up must not reset the session")
        assertTrue(notices.none { "重置" in it }, "a warm-up must not announce a reset, got $notices")
    }

    /** The common path: same document, new source. Nothing may be reset. */
    @Test
    fun `contract - the same document keeps the session`() {
        session.runInContract("val contractKeep = 1")
        session.runInContract("val contractMore = 2")

        assertEquals("3", session.evaluate("contractKeep + contractMore").value)
    }

    /** Different arguments are a different context too (ADR-0024). */
    @Test
    fun `contract - different arguments reset the session`() {
        session.runInContract("val contractArgs = 1", listOf("first"))

        session.runInContract("val next = 2", listOf("second"))

        assertTrue(
            session.evaluate("contractArgs").errors.isNotEmpty(),
            "changing arguments must discard the session"
        )
    }

    @Test
    fun `contract - value and type are reported`() {
        val result = session.evaluate("2 + 3")

        assertEquals("5", result.value)
        assertEquals("kotlin.Int", result.valueType)
    }

    @Test
    fun `contract - state persists between requests`() {
        session.runInContract("val contractAnswer = 42")

        assertEquals("43", session.evaluate("contractAnswer + 1").value)
    }

    @Test
    fun `contract - reset clears state`() {
        session.runInContract("val contractTemp = 1")
        session.reset()

        val result = session.evaluate("contractTemp")

        assertTrue(result.errors.isNotEmpty(), "variable should be gone after reset, got $result")
    }

    /**
     * Ticket 13, the assertion the whole feature exists for: a document that writes a file
     * must leave no file behind after a Check. The path is built inside the script from
     * `java.io.tmpdir` rather than interpolated, because a Windows literal would eat the
     * backslashes (`\\t` in `C:\\temp` is a tab) and the test would check the wrong file.
     */
    @Test
    fun `contract - check reports a compile error without running anything`() {
        val sideEffect = File(System.getProperty("java.io.tmpdir"), "ktsidle-check-side-effect.txt")
        sideEffect.delete()
        try {
            val source = """
                File(System.getProperty("java.io.tmpdir"), "ktsidle-check-side-effect.txt").writeText("x")
                val contractBad: Int = "not an int"
            """.trimIndent()

            val errors = session.check(source, contractPath)

            assertTrue(
                errors.any { "type mismatch" in it.message.lowercase() },
                "expected a type mismatch diagnostic, got $errors"
            )
            assertFalse(sideEffect.exists(), "Check ran the script: ${sideEffect.absolutePath} exists")
        } finally {
            sideEffect.delete()
        }
    }

    /** Line numbers survive the injected `@file:Repository` lines, just as they do for a run. */
    @Test
    fun `contract - check keeps the user line number and the document path`() {
        val errors = session.check("val ok = 1\nval contractBad: Int = \"nope\"", contractPath)

        val diagnostic = errors.firstOrNull { "type mismatch" in it.message.lowercase() }
        assertNotNull(diagnostic, "expected a type mismatch diagnostic, got $errors")
        assertEquals(2, diagnostic!!.line)
        assertEquals(contractPath, diagnostic.path)
    }

    /** A clean document says nothing at all: an empty list, not a success diagnostic. */
    @Test
    fun `contract - a sound document checks out with no diagnostics`() {
        assertTrue(session.check("val contractFine = 1\nprintln(contractFine)", contractPath).isEmpty())
    }

    /**
     * Ticket 13's second constraint: Check is not a reset. Both a passing and a failing
     * Check must leave the session's variables exactly where they were.
     */
    @Test
    fun `contract - a check leaves the session alone`() {
        session.runInContract("val contractSurvivor = 7")

        assertTrue(session.check("val other = 1", contractPath).isEmpty())
        assertEquals("7", session.evaluate("contractSurvivor").value, "a passing check reset the session")

        assertFalse(session.check("""val broken: Int = "nope"""", contractPath).isEmpty())
        assertEquals("7", session.evaluate("contractSurvivor").value, "a failing check reset the session")
    }

    /**
     * The regression point for history pollution: the compiled document must not become a
     * REPL line. If it did, this Run would meet a second copy of `contractOnce` and fail with
     * a redefinition instead of printing 42.
     */
    @Test
    fun `contract - checking a document does not change what running it means`() {
        val source = "val contractOnce = 41\nprintln(contractOnce + 1)"

        assertTrue(session.check(source, contractPath).isEmpty())

        val run = session.runInContract(source)
        assertEquals("42", run.stdout.trim())
        assertTrue(run.errors.isEmpty(), "the run after a check must succeed, got ${run.errors}")
    }

    @Test
    fun `contract - large output is not truncated`() {
        val result = session.runInContract("""println("x".repeat(2 * 1024 * 1024))""")

        assertEquals(2 * 1024 * 1024, result.stdout.trim().length)
    }

    /**
     * Ticket 31: the run's standard input is whatever the document was given. Before this,
     * `readln()` waited forever — the child's stdin was a pipe nobody wrote to and never
     * closed — so a hang here is the regression this case exists for.
     */
    @Test
    fun `contract - standard input reaches the script`() {
        var result: ExecutionResult? = null
        withinBudget("readln() was given nothing to read") {
            result = session.runInContract("println(readln())", stdin = "hello from stdin\n")
        }
        val answered = result!!

        assertEquals("hello from stdin", answered.stdout.trim())
        assertTrue(answered.errors.isEmpty(), "expected no diagnostics, got ${answered.errors}")
    }

    /**
     * Empty input must end the stream instead of hanging. This is the difference between
     * "this program cannot run input-reading scripts" and "the script read no input and
     * finished" — the first is a dead end, the second is a usable answer (ADR-0037).
     */
    @Test
    fun `contract - empty standard input is an immediate end of file`() {
        var result: ExecutionResult? = null
        withinBudget("an empty standard input must not wait") {
            result = session.runInContract("""println(readlnOrNull() ?: "EOF")""")
        }

        assertEquals("EOF", result!!.stdout.trim())
    }

    /** A failed read is a diagnostic, not a dead session: the next run still works. */
    @Test
    fun `contract - reading past the end reports a failure and the session survives`() {
        var failed: ExecutionResult? = null
        var after: ExecutionResult? = null
        withinBudget("readln() on an empty stream must fail, not wait") {
            failed = session.runInContract("readln()")
            after = session.runInContract("println(1 + 1)")
        }

        val failedRead = failed!!
        assertTrue(
            failedRead.errors.any { "ReadAfterEOF" in it.message },
            "expected a ReadAfterEOFException diagnostic, got ${failedRead.errors}"
        )
        assertEquals("2", after!!.stdout.trim(), "a failed read must not take the session with it")
    }

    /**
     * The stream is per request, not per session: a second run must not see what the first
     * one left. A session-wide stream would make the second read answer with the first
     * document's data — wrong, and silent, which is the worst kind of wrong.
     */
    @Test
    fun `contract - standard input does not leak into the next run`() {
        var second: ExecutionResult? = null
        withinBudget("the second run must see its own empty input") {
            session.runInContract("println(readln())", stdin = "first\n")
            second = session.runInContract("""println(readlnOrNull() ?: "EOF")""")
        }

        assertEquals("EOF", second!!.stdout.trim())
    }

    /** Proves the bytes survive unchanged: no platform charset, no CRLF rewriting. */
    @Test
    fun `contract - standard input keeps non-ASCII text intact`() {
        var result: ExecutionResult? = null
        withinBudget("non-ASCII standard input must not wait") {
            result = session.runInContract("println(readln())", stdin = "中文 😀\n")
        }

        assertEquals("中文 😀", result!!.stdout.trim())
    }

    /**
     * Runs the whole case with a ten-second budget, because the failure this guards against
     * is *not* an exception: an unwired stdin waits forever, and a test that waits forever
     * teaches nothing. On timeout the session is stopped so the rest of the contract can
     * still run (the in-process implementation cannot stop, and cannot reach this branch).
     *
     * One worker thread for the **whole** case, not one per call: the in-process engine's
     * REPL state is thread-affine, and handing request two to a different thread fails
     * inside the compiler (`psi2ir`, `SymbolTableSlice.noScope`) instead of exercising
     * input. The execution process would tolerate either shape; the contract has to suit
     * both.
     */
    private fun withinBudget(what: String, body: () -> Unit) {
        val latch = CountDownLatch(1)
        var failure: Throwable? = null
        val worker = Thread {
            try {
                body()
            } catch (thrown: Throwable) {
                failure = thrown
            } finally {
                latch.countDown()
            }
        }
        worker.isDaemon = true
        worker.start()
        if (!latch.await(10, TimeUnit.SECONDS)) {
            runCatching { session.stop() }
            fail<Unit>("$what（10 秒内没有回答）")
        }
        failure?.let { throw it }
    }

    /**
     * Ticket 03 hangs on this: the Shell decides to continue a line purely from this flag.
     * If the core ever reported an unfinished declaration as a compile error instead, the
     * input would turn into `...` for something the compiler will never accept more of.
     */
    @Test
    fun `contract - an unfinished declaration is incomplete, not broken`() {
        val partial = session.evaluate("fun contractSquare(n: Int) =")

        assertTrue(partial.incomplete, "expected incomplete, got $partial")
        assertTrue(partial.errors.isEmpty() || partial.incomplete, "incomplete must not be reported as a failure")

        val rest = session.evaluate("fun contractSquare(n: Int) =\n    n * n")

        assertTrue(!rest.incomplete, "the completed declaration should compile, got $rest")
        assertEquals("49", session.evaluate("contractSquare(7)").value)
    }
}
