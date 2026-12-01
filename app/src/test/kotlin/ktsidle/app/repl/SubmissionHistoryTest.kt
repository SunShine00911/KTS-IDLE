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
}
