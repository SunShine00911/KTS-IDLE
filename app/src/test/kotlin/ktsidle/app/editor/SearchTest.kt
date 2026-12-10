package ktsidle.app.editor

import ktsidle.app.editor.Search.Options
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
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

    /**
     * With wrapping off, the end of the matches is a place to stop, not a place to turn
     * around. -1 is what tells the caller "there is no next one" — the counters and the
     * status line are the caller's job (ticket v5-02).
     */
    @Test
    fun `with wrapping off the last match has no next one`() {
        val matches = listOf(0 until 3, 8 until 11, 16 until 19)

        assertEquals(-1, Search.nextIndex(matches, 2, wrap = false))
        assertEquals(2, Search.nextIndex(matches, 1, wrap = false), "before the end it still steps")
        assertEquals(-1, Search.indexAfter(matches, 18, wrap = false), "nothing after the caret")
        assertEquals(-1, Search.indexAfter(matches, 99, wrap = false))
    }

    @Test
    fun `with wrapping off the first match has no previous one`() {
        val matches = listOf(0 until 3, 8 until 11, 16 until 19)

        assertEquals(-1, Search.nextIndex(matches, 0, forward = false, wrap = false))
        assertEquals(1, Search.nextIndex(matches, 2, forward = false, wrap = false))
    }

    /** The default is what the bar has always done: wrapping on, so nothing changes for anyone. */
    @Test
    fun `wrapping stays on by default`() {
        assertTrue(Options().wrap)
        assertEquals(0, Search.nextIndex(listOf(0 until 1, 2 until 3), 1, wrap = Options().wrap))
    }

    /**
     * Going backwards starts at the caret, not at the end of the file (ticket v5-03).
     *
     * Strictly before: a caret sitting on a match's first character must step past it, or
     * Shift+F3 would keep re-selecting the match the reader is already looking at.
     */
    @Test
    fun `going back resumes before the caret`() {
        val matches = listOf(0 until 3, 8 until 11, 16 until 19)

        assertEquals(-1, Search.indexBefore(emptyList(), 0))
        assertEquals(-1, Search.indexBefore(matches, 0, wrap = false), "nothing above the first match")
        assertEquals(0, Search.indexBefore(matches, 4))
        assertEquals(1, Search.indexBefore(matches, 10), "the match the caret sits inside is not skipped")
        assertEquals(0, Search.indexBefore(matches, 8), "a caret on the first character steps past that match")
        assertEquals(1, Search.indexBefore(matches, 16))
    }

    /** With wrapping on, running out of matches above means continuing from the bottom. */
    @Test
    fun `going back with nothing above falls to the last match unless wrapping is off`() {
        val matches = listOf(0 until 3, 8 until 11, 16 until 19)

        assertEquals(2, Search.indexBefore(matches, 0, wrap = true))
        assertEquals(-1, Search.indexBefore(matches, 0, wrap = false))
    }
}
