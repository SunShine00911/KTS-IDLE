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
    fun `whole word recognises non-ASCII identifiers in literal and regex mode`() {
        val text = "变量 = 1\ncafé = 2\ncafé2 = 3"
        val literal = Options(wholeWord = true)
        val regex = Options(wholeWord = true, regex = true)

        assertEquals(listOf(0 until 2), Search.findAll(text, "变量", literal))
        assertEquals(listOf(0 until 2), Search.findAll(text, "变量", regex))
        assertEquals(listOf(7 until 11), Search.findAll(text, "café", literal))
        assertEquals(listOf(7 until 11), Search.findAll(text, "café", regex))
    }

    @Test
    fun `whole word treats dollar as part of an identifier in both modes`() {
        val text = "foo$ foo"
        val literal = Options(wholeWord = true)
        val regex = Options(wholeWord = true, regex = true)

        assertEquals(listOf(5 until 8), Search.findAll(text, "foo", literal))
        assertEquals(listOf(5 until 8), Search.findAll(text, "foo", regex))
        assertEquals(listOf(0 until 4, 5 until 9), Search.findAll("foo$ foo$", "foo$", literal))
        assertEquals(listOf(0 until 4, 5 until 9), Search.findAll("foo$ foo$", "foo\\$", regex))
    }

    @Test
    fun `regex search folds Unicode case the same way literal search does`() {
        val text = "Übung"

        assertEquals(listOf(0 until 5), Search.findAll(text, "übung"))
        assertEquals(listOf(0 until 5), Search.findAll(text, "übung", Options(regex = true)))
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

    // ---- regular expressions (ticket v5-01) ---------------------------------

    /**
     * The old comment in `Search` said a search box must not be a query language. The honest
     * version is "off by default": a `(` typed with the box unchecked stays a character.
     */
    @Test
    fun `a pattern-looking query is literal unless the box is checked`() {
        assertEquals(listOf(0 until 3), Search.findAll("a(b)c", "a(b"))
        assertEquals(null, Search.find("a(b)c", "a(b").error)
        assertTrue(Search.find("a(b)c", "a(b", Options(regex = true)).error != null, "regex mode reads it as an unclosed group")
    }

    @Test
    fun `regex matches by pattern and never overlaps`() {
        assertEquals(listOf(0 until 3), Search.findAll("aaa", "a+", Options(regex = true)))
        assertEquals(listOf(0 until 2, 2 until 4), Search.findAll("abab", "ab", Options(regex = true)))
        assertEquals(listOf(6 until 9), Search.findAll("Foo x foo", "foo", Options(regex = true, caseSensitive = true)))
    }

    /**
     * A broken pattern is a message, not an exception: it is typed into a text field one
     * keystroke at a time, so half of every pattern in progress is invalid.
     */
    @Test
    fun `an invalid pattern reports where it went wrong`() {
        val result = Search.find("x", "(", Options(regex = true))

        assertEquals(emptyList<IntRange>(), result.ranges)
        assertTrue(result.error!!.contains("@1"), result.error)
    }

    /**
     * IDLE refuses `(?i)foo` with 整词 on because Python's `re` insists a global flag be the
     * first thing in the pattern, and the wrap puts `\b(?:` in front of it. Java lets an
     * embedded flag appear mid-pattern, so the same combination just works here. Recorded as a
     * divergence in the parity ledger rather than reproduced as an error.
     */
    @Test
    fun `whole word tolerates an embedded flag that Python would refuse`() {
        val result = Search.find("FOO foo", "(?i)foo", Options(regex = true, wholeWord = true, caseSensitive = true))

        assertEquals(null, result.error)
        assertEquals(listOf(0 until 3, 4 until 7), result.ranges)
    }

    /**
     * A pathological pattern must not freeze the event thread: the matcher's character
     * source checks a deadline and reports the budget instead of running to completion.
     */
    @Test
    fun `catastrophic backtracking is cut off by the time budget`() {
        val text = "a".repeat(24) + "!"

        val started = System.nanoTime()
        // The backreference defeats the engine's literal/anchor shortcuts, so this pattern
        // really backtracks exponentially without a budget.
        val result = Search.find(text, "(a+)+\\1$", Options(regex = true), budgetMs = 5)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertEquals(emptyList<IntRange>(), result.ranges)
        assertTrue(result.error != null, "a runaway pattern must report a timeout")
        assertTrue(elapsedMs < 2_000, "the search took $elapsedMs ms despite a 5 ms budget")
    }

    @Test
    fun `a pattern too deeply nested reports an error instead of escaping as StackOverflowError`() {
        val query = "(".repeat(20_000) + "a" + ")".repeat(20_000)

        val result = Search.find("a", query, Options(regex = true))

        assertEquals(emptyList<IntRange>(), result.ranges)
        assertTrue(result.error != null, "a stack overflow must be reported like any other bad pattern")
    }

    @Test
    fun `whole word wraps a pattern without changing what it matches`() {
        val options = Options(regex = true, wholeWord = true)

        assertEquals(listOf(0 until 3, 18 until 21), Search.findAll("foo foobar barfoo foo", "foo", options))
        assertEquals(
            listOf(4 until 10),
            Search.findAll("say foobar here", "foo.\\w*", Options(regex = true)),
            "'.' eats the b, \\w* the rest"
        )
    }

    /** `\0` is the whole match, `\1..\9` the groups — Python's spelling, since that is the model. */
    @Test
    fun `the replacement expands groups the way IDLE does`() {
        val text = "a.b(c)"
        val match = Search.compile("(\\w+)\\.(\\w+)\\((\\w+)\\)", Options(regex = true)).regex.find(text)!!

        assertEquals("b(a, c)", Search.expand("\\2(\\1, \\3)", match))
        assertEquals("a.b(c)", Search.expand("\\0", match))
        assertEquals("\\", Search.expand("\\\\", match), "a doubled backslash is one backslash")
        assertEquals("x\\q", Search.expand("x\\q", match), "a backslash before anything else stays literal")
        assertEquals("plain", Search.expand("plain", match))
    }

    @Test
    fun `case folding that changes length does not shift later matches`() {
        val text = "\u0130 abc"

        assertEquals(listOf(2 until 5), Search.findAll(text, "abc"))
        assertEquals(listOf(2 until 5), Search.findAll(text, "abc", Options(wholeWord = true)))
    }
}
