package ktsidle.app.editor

/**
 * Auto-indentation rules for the editor (ADR-0015, ticket 35): the next line is indented to
 * the widest of
 *
 *  - the current line's leading whitespace, and
 *  - the line holding the innermost unclosed bracket, plus one level.
 *
 * Braces inside strings and comments do not count, which is why this delegates to
 * [KotlinSyntax]. Bracket pairing rather than "the previous character is `{`" is what makes
 * multi-line argument lists line up and `}` fall back to its block's column.
 */
object IndentationPolicy {

    /** One indentation level. The width lives in [TabStops] so backspace agrees with it. */
    const val INDENT_UNIT = "    "

    private const val OPENERS = "([{"

    /** One unclosed bracket, remembering the indentation of the line it sits on. */
    private data class Open(val char: Char, val lineIndent: String)

    /** Whitespace to insert after the newline that replaces the caret at [caret]. */
    fun indentAfterNewline(text: String, caret: Int): String {
        val position = caret.coerceIn(0, text.length)
        val lineStart = lineStartOf(text, position)
        val currentIndent = leadingWhitespace(text.substring(lineStart, position))
        val innermost = innermostOpen(text, position)
        val innerIndent = innermost?.let { it.lineIndent + INDENT_UNIT }
        return widest(currentIndent, innerIndent)
    }

    /**
     * Indentation for a closer (`}`, `)`, `]`) typed at the start of a line, or null when
     * there is no matching opener to fall back to.
     *
     * A `}` on its own line belongs to the block it closes, not one level inside it, so this
     * answers with the opener's line indentation rather than that plus a level. The caller
     * only re-indents when the line holds nothing but whitespace, so a closer typed in the
     * middle of an expression keeps whatever column the user put it at.
     */
    fun indentForCloser(text: String, caret: Int, closer: Char): String? {
        val position = caret.coerceIn(0, text.length)
        val blankPrefix = text.substring(lineStartOf(text, position), position).isBlank()
        val open = innermostOpen(text, position)
        return if (blankPrefix && open != null && open.char == openerFor(closer)) open.lineIndent else null
    }

    private fun openerFor(closer: Char): Char? = when (closer) {
        '}' -> '{'
        ')' -> '('
        ']' -> '['
        else -> null
    }

    /** The unclosed bracket closest to [upTo], ignoring anything inside a literal or comment. */
    private fun innermostOpen(text: String, upTo: Int): Open? {
        val prefix = text.substring(0, upTo)
        val literals = KotlinSyntax.tokenize(prefix)
            .filter { it.kind == TokenKind.STRING || it.kind == TokenKind.CHAR || it.kind == TokenKind.COMMENT }
            .map { it.start until it.end }

        val stack = ArrayDeque<Open>()
        var index = 0
        var literal = 0
        while (index < prefix.length) {
            if (literal < literals.size && index >= literals[literal].first) {
                index = literals[literal].last + 1
                literal++
                continue
            }
            when (val char = prefix[index]) {
                in OPENERS -> stack.addLast(Open(char, leadingWhitespaceOfLineAt(prefix, index)))
                ')', ']', '}' -> if (stack.isNotEmpty() && stack.last().char == openerFor(char)) stack.removeLast()
            }
            index++
        }
        return stack.lastOrNull()
    }

    private fun leadingWhitespaceOfLineAt(text: String, offset: Int): String =
        leadingWhitespace(text.substring(lineStartOf(text, offset), offset))

    private fun lineStartOf(text: String, offset: Int): Int =
        text.lastIndexOf('\n', offset - 1).let { if (it < 0) 0 else it + 1 }

    private fun leadingWhitespace(text: String) = text.takeWhile { it == ' ' || it == '\t' }

    /**
     * The wider of two indents, counting a tab as one indent unit: `"\t"` and `"    "` are
     * the same depth, and the answer keeps the form the file already uses.
     */
    private fun widest(lineIndent: String, innerIndent: String?): String {
        if (innerIndent == null) return lineIndent
        return if (width(innerIndent) > width(lineIndent)) innerIndent else lineIndent
    }

    private fun width(indent: String): Int = TabStops.width(indent)
}

