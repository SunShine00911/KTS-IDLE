package ktsidle.app.editor

/**
 * Auto-indentation rules for the editor (ADR-0015): copy the current line's
 * indentation, and add one level after a `{` that opens a block. Braces inside
 * strings and comments do not count, which is why this delegates to [KotlinSyntax].
 */
object IndentationPolicy {

    const val INDENT_UNIT = "    "

    /** Whitespace to insert after the newline that replaces the caret at [caret]. */
    fun indentAfterNewline(text: String, caret: Int): String {
        val position = caret.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', position - 1).let { if (it < 0) 0 else it + 1 }
        val linePrefix = text.substring(lineStart, position)

        if (linePrefix.isBlank()) return indentationOfLastCodeLine(text, lineStart)

        val indent = leadingWhitespace(linePrefix)
        val opensBlock = opensBlock(text, position)
        return if (opensBlock) indent + INDENT_UNIT else indent
    }

    private fun indentationOfLastCodeLine(text: String, lineStart: Int): String {
        if (lineStart == 0) return ""
        val previousLines = text.substring(0, lineStart - 1).split('\n')
        var offset = lineStart - 1
        for (line in previousLines.asReversed()) {
            if (line.isNotBlank()) {
                val indent = leadingWhitespace(line)
                return if (opensBlock(text, offset)) indent + INDENT_UNIT else indent
            }
            offset -= line.length + 1
        }
        return ""
    }

    private fun leadingWhitespace(text: String) = text.takeWhile { it == ' ' || it == '\t' }

    /** Whether the last non-blank character before [upToExclusive] is a code `{`. */
    private fun opensBlock(text: String, upToExclusive: Int): Boolean {
        var i = upToExclusive - 1
        while (i >= 0 && text[i].isWhitespace()) i--
        if (i < 0 || text[i] != '{') return false
        return !KotlinSyntax.tokenize(text.substring(0, i + 1)).isInsideLiteralOrComment(i)
    }
}
