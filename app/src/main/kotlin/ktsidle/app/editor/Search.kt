package ktsidle.app.editor

/**
 * Plain-text search for the find bar (ticket 05). No regular expressions: the field is a
 * search box, not a query language, and a user typing `(` should not get a syntax error.
 */
object Search {

    data class Options(
        val caseSensitive: Boolean = false,
        val wholeWord: Boolean = false,
        /** `Wrap around` in IDLE's dialog: on by default, off means "stop at the end". */
        val wrap: Boolean = true
    )

    /** Half-open ranges (`first until last`), left to right, never overlapping. */
    fun findAll(text: String, query: String, options: Options = Options()): List<IntRange> {
        if (query.isEmpty()) return emptyList()
        val haystack = if (options.caseSensitive) text else text.lowercase()
        val needle = if (options.caseSensitive) query else query.lowercase()
        val found = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val at = haystack.indexOf(needle, from)
            if (at < 0) break
            val end = at + needle.length
            if (!options.wholeWord || isWholeWord(text, at, end)) found += at until end
            // Non-overlapping: "aa" in "aaaa" is two matches, not three, or replace-all would
            // rewrite a region twice.
            from = at + needle.length
        }
        return found
    }

    /**
     * The match after [index] in document order, wrapping at the end. -1 means "no match is
     * current yet", which is how the first F3 lands on the first match — and, with [wrap] off,
     * also "there is no next one": the end of the list is a place to stop, not to turn around.
     */
    fun nextIndex(matches: List<IntRange>, index: Int, forward: Boolean = true, wrap: Boolean = true): Int {
        if (matches.isEmpty()) return -1
        if (index !in matches.indices) return if (forward) 0 else matches.lastIndex
        if (forward) {
            if (index + 1 < matches.size) return index + 1
            return if (wrap) 0 else -1
        }
        if (index - 1 >= 0) return index - 1
        return if (wrap) matches.lastIndex else -1
    }

    /**
     * Index of the first match at or after [offset]; the caret decides where the search
     * resumes. With [wrap] off, a caret past the last match has nothing left to find.
     */
    fun indexAfter(matches: List<IntRange>, offset: Int, wrap: Boolean = true): Int {
        val found = matches.indexOfFirst { it.first >= offset }
        return when {
            found >= 0 -> found
            wrap -> 0
            else -> -1
        }
    }

    /**
     * Index of the last match that starts strictly before [offset]: the caret decides where a
     * backward search resumes, and a caret sitting on a match's first character steps past it
     * instead of re-selecting what the reader is already looking at.
     *
     * With [wrap] off, running out of matches above means "stop"; with it on, continue from
     * the bottom, which is what F3 has always done.
     */
    fun indexBefore(matches: List<IntRange>, offset: Int, wrap: Boolean = true): Int {
        val found = matches.indexOfLast { it.first < offset }
        return when {
            found >= 0 -> found
            wrap && matches.isNotEmpty() -> matches.lastIndex
            else -> -1
        }
    }

    private fun isWholeWord(text: String, start: Int, end: Int): Boolean {
        val before = if (start == 0) null else text[start - 1]
        val after = if (end >= text.length) null else text[end]
        return !isWordChar(before) && !isWordChar(after)
    }

    private fun isWordChar(char: Char?): Boolean =
        char != null && (char.isLetterOrDigit() || char == '_')
}
