package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * `Words` is shared by two features (ticket 01's prefill and ticket 03's help key), so what it
 * means by "the word at the caret" has to be decided once, here, rather than twice in the call
 * sites.
 */
class WordsTest {

    private val text = "val greeting = StringBuilder().append(42)"

    private fun at(caret: Int): String? = Words.at(text, caret)

    @Test
    fun `a caret inside a word returns the whole word`() {
        assertEquals("greeting", at(8))
    }

    @Test
    fun `a caret right before a word still returns it`() {
        assertEquals("greeting", at(4))
    }

    @Test
    fun `a caret right after a word returns it, not the next one`() {
        assertEquals("greeting", at(12))
    }

    @Test
    fun `a qualified name comes back whole from either half`() {
        val chained = "java.util.List"

        assertEquals("java.util.List", Words.at(chained, 6))
        assertEquals("java.util.List", Words.at(chained, 11))
        assertEquals("java.util.List", Words.at(chained, 0))
    }

    @Test
    fun `whitespace has no word`() {
        assertNull(at(13))
        assertNull(Words.at("   ", 1))
    }

    @Test
    fun `a bare number is not a lookup`() {
        assertNull(at(48))
    }

    @Test
    fun `the end of the text is a valid place to ask`() {
        assertEquals("x", Words.at("val x", 5))
        assertNull(Words.at("", 0))
    }

    @Test
    fun `an offset outside the text does not throw`() {
        assertEquals("val", Words.at(text, -5))
        assertEquals("x.append", Words.at("x.append", 100))
    }
}
