package ktsidle.app.editor

/**
 * Alt+/ — replace the word before the caret with another word that starts the same way
 * (ADR-0040, ticket 45). A port of IDLE's `autoexpand.py`.
 *
 * This is not completion: no types, no popup, no interruption. It only recycles words the
 * user has already typed into this buffer, which is why it stays inside ADR-0007's boundary
 * while "completion" stays outside it.
 */
object WordExpander {

    /**
     * Where the cycle stands. Pressing the key again is only meaningful if the caret has not
     * moved and the line has not changed since — that is IDLE's reset rule, and it is what
     * makes a plain cursor move start a fresh search instead of continuing an old one.
     */
    data class Cycle(val words: List<String>, val index: Int, val caret: Int, val line: String)

    /** Replace `[from, to)` with [word]; [next] is the state the following press continues from. */
    data class Expansion(val from: Int, val to: Int, val word: String, val next: Cycle)

    /**
     * The next expansion, or null when there is nothing to do: no word before the caret, or
     * no other word in the buffer starting with it.
     */
    fun expand(text: String, caret: Int, previous: Cycle? = null): Expansion? {
        val position = caret.coerceIn(0, text.length)
        val prefix = prefixBefore(text, position)
        if (prefix.isEmpty()) return null

        val resuming = previous != null && previous.caret == position && previous.line == lineAt(text, position)
        val words = if (resuming) previous.words else candidates(text, position, prefix)
        val index = if (resuming) previous.index else 0
        if (words.isEmpty() || index !in words.indices) return null

        val word = words[index]
        val from = position - prefix.length
        val updated = text.replaceRange(from, position, word)
        val caretAfter = from + word.length
        return Expansion(
            from = from,
            to = position,
            word = word,
            next = Cycle(words, (index + 1) % words.size, caretAfter, lineAt(updated, caretAfter))
        )
    }

    /**
     * Words sharing [prefix], nearest first: backwards from the caret to the top of the file,
     * then forwards from the caret to the end. The typed prefix itself comes last, so one
     * full turn returns to "nothing expanded" — without that the cycle has no exit.
     */
    private fun candidates(text: String, caret: Int, prefix: String): List<String> {
        val wordStart = caret - prefix.length
        val pattern = Regex("\\b" + Regex.escape(prefix) + "\\w+")
        val found = LinkedHashSet<String>()
        pattern.findAll(text.substring(0, wordStart)).map { it.value }.toList().asReversed().forEach { found += it }
        pattern.findAll(text.substring(caret)).map { it.value }.forEach { found += it }
        if (found.isEmpty()) return emptyList()
        found += prefix
        return found.toList()
    }

    /** The run of word characters immediately before [offset]; empty at a boundary. */
    private fun prefixBefore(text: String, offset: Int): String {
        var start = offset
        while (start > 0 && isWordChar(text[start - 1])) start--
        return text.substring(start, offset)
    }

    /**
     * ASCII only, like IDLE's `string.ascii_letters + string.digits + "_"` and like the `\w`
     * in the search pattern. Counting `Char.isLetterOrDigit` would make a run of Chinese text
     * one giant "word" and let the expansion walk into the middle of a comment.
     */
    private fun isWordChar(char: Char): Boolean =
        char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char == '_'

    private fun lineAt(text: String, offset: Int): String {
        val start = text.lastIndexOf('\n', offset - 1).let { if (it < 0) 0 else it + 1 }
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        return text.substring(start, end)
    }
}
