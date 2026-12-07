package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Ticket 45: Alt+/ recycles words the buffer already holds. */
class WordExpanderTest {

    @Test
    fun `the nearest earlier word wins, and the typed prefix comes last`() {
        val text = "counter count"
        val expansion = WordExpander.expand(text, text.length, previous = null)

        assertEquals("counter", expansion?.word)
        assertEquals(8, expansion?.from)
        assertEquals(13, expansion?.to)
        assertEquals(listOf("counter", "count"), expansion?.next?.words)
    }

    @Test
    fun `pressing again walks the cycle and comes back to where it started`() {
        val text = "counter count"
        val first = WordExpander.expand(text, text.length, previous = null)!!
        val afterFirst = text.replaceRange(first.from, first.to, first.word)

        val second = WordExpander.expand(afterFirst, first.next.caret, first.next)!!
        assertEquals("count", second.word, "the second press returns to what was typed")
    }

    @Test
    fun `words earlier in the file come nearest first`() {
        val text = "ab1 ab2 ab3 ab"
        val expansion = WordExpander.expand(text, text.length, previous = null)

        assertEquals(listOf("ab3", "ab2", "ab1", "ab"), expansion?.next?.words)
    }

    @Test
    fun `words after the caret are offered too`() {
        val text = "ab\nab1 ab2"
        val expansion = WordExpander.expand(text, 2, previous = null)

        assertEquals(listOf("ab1", "ab2", "ab"), expansion?.next?.words)
    }

    @Test
    fun `a prefix with no other word offers nothing`() {
        assertNull(WordExpander.expand("variable pri", 12, previous = null))
    }

    @Test
    fun `no word before the caret offers nothing`() {
        assertNull(WordExpander.expand("val a = 1", 8))
        assertNull(WordExpander.expand("", 0))
    }

    @Test
    fun `duplicate words appear once`() {
        val text = "ab1 ab1 ab1 ab"
        val expansion = WordExpander.expand(text, text.length, previous = null)

        assertEquals(listOf("ab1", "ab"), expansion?.next?.words)
    }

    @Test
    fun `moving the caret starts a fresh search instead of continuing the cycle`() {
        val text = "counter count"
        val first = WordExpander.expand(text, text.length, previous = null)!!
        val afterFirst = text.replaceRange(first.from, first.to, first.word)

        // Same buffer, different caret: the stored cycle is stale, so the nearest earlier
        // word wins again rather than continuing from where it left off.
        val moved = WordExpander.expand(afterFirst, 7, first.next)

        assertNull(moved, "nothing else in the buffer shares 'counter'")
    }

    @Test
    fun `a word next to punctuation is still a word`() {
        val text = "println(\"x\"); print"
        val expansion = WordExpander.expand(text, text.length, previous = null)

        assertEquals("println", expansion?.word)
    }
}
