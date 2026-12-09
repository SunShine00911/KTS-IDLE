package ktsidle.app.editor

/**
 * The identifier a keystroke at the caret refers to (ticket 03's Shift+F1, ticket 01's prefill).
 *
 * Kept as a pure function over text and offset so both features agree on what "the word under
 * the caret" means — the failure mode of two implementations is a help key that looks up a
 * different symbol than the search box was seeded with.
 */
internal object Words {

    private fun isWordChar(char: Char): Boolean = char.isLetterOrDigit() || char == '_' || char == '$'

    /**
     * The word at [offset], or the one ending just before it, extended across `.` so a
     * qualified name (`StringBuilder.append`) comes back whole.
     *
     * Returns null for whitespace and for a bare number: `42` is a value, and looking it up in
     * a language reference is not a lookup.
     */
    fun at(text: String, offset: Int): String? {
        val caret = offset.coerceIn(0, text.length)
        val index = anchor(text, caret) ?: return null
        val start = expandLeft(text, startOfRun(text, index))
        val end = expandRight(text, endOfRun(text, index))
        val word = text.substring(start, end)
        if (word.isEmpty() || word.all { it.isDigit() }) return null
        return word
    }

    /** The caret sits on a word character, or just after one; otherwise there is nothing to ask about. */
    private fun anchor(text: String, caret: Int): Int? = when {
        caret < text.length && isWordChar(text[caret]) -> caret
        caret > 0 && isWordChar(text[caret - 1]) -> caret - 1
        else -> null
    }

    private fun startOfRun(text: String, index: Int): Int {
        var start = index
        while (start > 0 && isWordChar(text[start - 1])) start--
        return start
    }

    private fun endOfRun(text: String, index: Int): Int {
        var end = index
        while (end < text.length && isWordChar(text[end])) end++
        return end
    }

    /** `foo.bar` with the caret in either half is one lookup, not two. */
    private fun expandLeft(text: String, from: Int): Int {
        var start = from
        while (start >= 1 && text[start - 1] == '.') {
            var segment = start - 1
            while (segment > 0 && isWordChar(text[segment - 1])) segment--
            if (segment == start - 1) return start
            start = segment
        }
        return start
    }

    private fun expandRight(text: String, from: Int): Int {
        var end = from
        while (end + 1 < text.length && text[end] == '.' && isWordChar(text[end + 1])) {
            var next = end + 1
            while (next < text.length && isWordChar(text[next])) next++
            end = next
        }
        return end
    }
}
