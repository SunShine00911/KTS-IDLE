package ktsidle.app.repl

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ReplInputTest {

    private val submitted = mutableListOf<String>()
    private val input = ReplInput().apply {
        onSubmit = {
            submitted += it
            true
        }
    }

    @Test
    fun `enter submits the current text and clears the field`() {
        input.setInput("1 + 1")

        input.pressEnter()

        assertEquals(listOf("1 + 1"), submitted)
        assertEquals("", input.inputText())
    }

    @Test
    fun `blank input is ignored`() {
        input.setInput("   ")

        input.pressEnter()

        assertEquals(emptyList<String>(), submitted)
    }

    @Test
    fun `up and down walk the submission history`() {
        input.setInput("first")
        input.pressEnter()
        input.setInput("second")
        input.pressEnter()

        input.historyUp()
        assertEquals("second", input.inputText())

        input.historyUp()
        assertEquals("first", input.inputText())

        input.historyDown()
        assertEquals("second", input.inputText())
    }

    @Test
    fun `history up keeps an unsent draft`() {
        input.setInput("first")
        input.pressEnter()
        input.setInput("half typed")

        input.historyUp()
        assertEquals("first", input.inputText())

        input.historyDown()
        assertEquals("half typed", input.inputText())
    }

    @Test
    fun `a rejected submission keeps the text and skips the history`() {
        val rejecting = ReplInput()
        rejecting.setInput("1 + 1")

        rejecting.pressEnter()

        assertEquals("1 + 1", rejecting.inputText())
        rejecting.historyUp()
        assertEquals("1 + 1", rejecting.inputText(), "nothing should have been recorded")
    }

    @Test
    fun `disabling the input blocks submissions`() {
        input.setInput("1 + 1")
        input.setInputEnabled(false)

        input.pressEnter()

        assertEquals(emptyList<String>(), submitted)
    }
}
