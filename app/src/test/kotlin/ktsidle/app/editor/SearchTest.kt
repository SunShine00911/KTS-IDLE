package ktsidle.app.editor

import ktsidle.app.editor.Search.Options
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Ticket 05: the search box is a plain-text matcher, so every rule is asserted directly. */
class SearchTest {

    @Test
    fun `an empty query matches nothing`() {
        assertEquals(emptyList<IntRange>(), Search.findAll("anything", ""))
    }

    @Test
    fun `matching ignores case by default and honours the switch`() {
        assertEquals(listOf(0 until 3, 6 until 9), Search.findAll("Foo x foo", "foo"))
        assertEquals(listOf(6 until 9), Search.findAll("Foo x foo", "foo", Options(caseSensitive = true)))
    }

    @Test
    fun `whole word skips matches inside identifiers`() {
        val text = "foo foobar barfoo foo"

        assertEquals(listOf(0 until 3, 18 until 21), Search.findAll(text, "foo", Options(wholeWord = true)))
    }

    @Test
    fun `matches never overlap`() {
        assertEquals(listOf(0 until 2, 2 until 4), Search.findAll("aaaa", "aa"))
        assertEquals(listOf(0 until 2), Search.findAll("aa", "aa"))
    }

    @Test
    fun `next wraps around and starts at the first match`() {
        val matches = listOf(0 until 3, 8 until 11, 16 until 19)

        assertEquals(0, Search.nextIndex(matches, -1))
        assertEquals(1, Search.nextIndex(matches, 0))
        assertEquals(0, Search.nextIndex(matches, 2), "the last match wraps to the first")
        assertEquals(2, Search.nextIndex(matches, 0, forward = false))
        assertEquals(-1, Search.nextIndex(emptyList(), 0))
    }

    @Test
    fun `the resume point follows the caret`() {
        val matches = listOf(0 until 3, 8 until 11, 16 until 19)

        assertEquals(0, Search.indexAfter(matches, 0))
        assertEquals(1, Search.indexAfter(matches, 4))
        assertEquals(0, Search.indexAfter(matches, 99), "past the end wraps to the first match")
    }
}
