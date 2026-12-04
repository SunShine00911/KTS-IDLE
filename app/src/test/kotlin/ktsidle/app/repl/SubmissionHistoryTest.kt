package ktsidle.app.repl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SubmissionHistoryTest {

    @Test
    fun `walks back through submissions`() {
        val history = SubmissionHistory()
        history.record("first")
        history.record("second")

        assertEquals("second", history.previous(""))
        assertEquals("first", history.previous(""))
        assertEquals("first", history.previous(""))
    }

    @Test
    fun `walks forward and returns to the draft`() {
        val history = SubmissionHistory()
        history.record("first")
        history.record("second")

        history.previous("typed")
        history.previous("typed")

        assertEquals("second", history.next())
        assertEquals("typed", history.next())
        assertEquals("typed", history.next())
    }

    @Test
    fun `blank submissions are not recorded`() {
        val history = SubmissionHistory()
        history.record("   ")

        assertNull(history.previous(""))
    }

    @Test
    fun `keeps only the newest entries`() {
        val history = SubmissionHistory(limit = 3)
        listOf("a", "b", "c", "d").forEach(history::record)

        assertEquals("d", history.previous(""))
        assertEquals("c", history.previous(""))
        assertEquals("b", history.previous(""))
        assertEquals("b", history.previous(""))
    }

    @Test
    fun `recording returns the cursor to the newest entry`() {
        val history = SubmissionHistory()
        history.record("first")
        history.previous("")

        history.record("second")

        assertEquals("second", history.previous(""))
    }

    // ---- ticket 03: prefix browsing ------------------------------------------

    @Test
    fun `only entries starting with the typed prefix are offered`() {
        val history = SubmissionHistory()
        listOf("println(1)", "val a = 1", "private val b = 2", "printAll()").forEach(history::record)

        assertEquals("printAll()", history.previous("pri"))
        assertEquals("private val b = 2", history.previous("pri"))
        assertEquals("println(1)", history.previous("pri"))
    }

    @Test
    fun `leaving the prefix restores the draft`() {
        val history = SubmissionHistory()
        listOf("println(1)", "val a = 1").forEach(history::record)

        history.previous("pri")
        history.next()

        assertEquals("pri", history.next())
    }

    @Test
    fun `browsing without a prefix still reaches every entry`() {
        val history = SubmissionHistory()
        listOf("println(1)", "val a = 1").forEach(history::record)

        assertEquals("val a = 1", history.previous(""))
        assertEquals("println(1)", history.previous(""))
    }

    @Test
    fun `a prefix with no match falls back to the whole history`() {
        val history = SubmissionHistory()
        history.record("println(1)")

        // A draft that matches nothing must not turn ↑ into a no-op: plain recall still works.
        assertEquals("println(1)", history.previous("zzz"))
        assertEquals("zzz", history.next())
    }
}
