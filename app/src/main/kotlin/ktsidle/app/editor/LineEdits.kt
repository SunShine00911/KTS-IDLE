package ktsidle.app.editor

/**
 * Text rules that rewrite lines: commenting and indenting a selection (ticket 05), and
 * stripping trailing whitespace from the whole document (v8-01).
 *
 * All of them are pure `String -> String` so the rules — which lines count, what "commented"
 * means, where spaces go — are testable without a document, a caret or an undo manager. The
 * editor applies the result as one text replacement, which is also what makes `Ctrl+Z` undo
 * the whole block rather than line by line.
 */
object LineEdits {

    private val DEFAULT_STYLE = IndentStyle()

    private const val COMMENT = "//"
    private const val COMMENT_PREFIX = "// "

    /** Half-open character range covering whole lines, from the first to the last touched. */
    fun lineRange(text: String, selectionStart: Int, selectionEnd: Int): IntRange {
        val start = text.lastIndexOf('\n', (selectionStart - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lastTouched = if (selectionEnd > selectionStart) selectionEnd - 1 else selectionStart
        val end = text.indexOf('\n', lastTouched.coerceIn(0, text.length)).let { if (it < 0) text.length else it }
        return start until end
    }

    /**
     * Adds `// ` to every non-blank line in the selection, or removes it again when every
     * non-blank line is already commented. Blank lines are left alone so the block does not
     * grow trailing whitespace.
     */
    fun toggleComment(text: String, selectionStart: Int, selectionEnd: Int): String {
        val range = lineRange(text, selectionStart, selectionEnd)
        val block = text.substring(range.first, range.last + 1)
        val lines = block.split("\n")
        val meaningful = lines.filter { it.isNotBlank() }
        if (meaningful.isEmpty()) return text

        val alreadyCommented = meaningful.all { it.trimStart().startsWith(COMMENT) }
        val rewritten = lines.joinToString("\n") { line ->
            when {
                line.isBlank() -> line
                alreadyCommented -> uncomment(line)
                else -> line.substring(0, indentEnd(line)) + COMMENT_PREFIX + line.substring(indentEnd(line))
            }
        }
        return text.replaceRange(range.first, range.last + 1, rewritten)
    }

    /** One indent unit on every non-blank line of the selection (ADR-0017). */
    fun indent(text: String, selectionStart: Int, selectionEnd: Int, style: IndentStyle = DEFAULT_STYLE): String {
        val range = lineRange(text, selectionStart, selectionEnd)
        val rewritten = text.substring(range.first, range.last + 1).split("\n").joinToString("\n") { line ->
            if (line.isBlank()) line else style.unit + line
        }
        return text.replaceRange(range.first, range.last + 1, rewritten)
    }

    /** Removes up to one indent unit of leading spaces from every non-blank line. */
    fun outdent(text: String, selectionStart: Int, selectionEnd: Int, style: IndentStyle = DEFAULT_STYLE): String {
        val range = lineRange(text, selectionStart, selectionEnd)
        val rewritten = text.substring(range.first, range.last + 1).split("\n").joinToString("\n") { line ->
            // Only leading spaces count: "no indent" has one inside it, and taking that away
            // would eat a letter.
            val removable = line.takeWhile { it == ' ' }.length.coerceAtMost(style.width)
            if (line.isBlank() || removable == 0) line else line.drop(removable)
        }
        return text.replaceRange(range.first, range.last + 1, rewritten)
    }

    /** Strips trailing spaces and tabs from every line; returns the text unchanged if clean. */
    fun trimTrailingWhitespace(text: String): String =
        text.split("\n").joinToString("\n") { it.trimEnd(' ', '\t') }

    /**
     * IDLE's Format → Strip Trailing Whitespace (v8-01): every line loses its trailing spaces
     * and tabs, and a file that ends with a newline has its extra endlines folded into one.
     *
     * Only spaces and tabs go — a bare `\r` is left alone because the loader normalises `\r\n`
     * on open. A file with no final newline has no "end" to clean, so its tail is untouched.
     * Returns the argument itself when nothing changes, so identity means "no edit".
     */
    fun rstrip(text: String): String {
        val trimmed = trimTrailingWhitespace(text)
        val cleaned = when {
            !trimmed.endsWith("\n") -> trimmed
            else -> trimmed.trimEnd('\n').let { if (it.isEmpty()) "" else it + "\n" }
        }
        return if (cleaned == text) text else cleaned
    }

    /** Removes the comment marker this tool adds, and only that. */
    private fun uncomment(line: String): String {
        val indent = indentEnd(line)
        val body = line.substring(indent)
        return when {
            body.startsWith(COMMENT_PREFIX) -> line.substring(0, indent) + body.removePrefix(COMMENT_PREFIX)
            body.startsWith(COMMENT) -> line.substring(0, indent) + body.removePrefix(COMMENT)
            else -> line
        }
    }

    private fun indentEnd(line: String) = line.indexOfFirst { it != ' ' && it != '\t' }.let { if (it < 0) line.length else it }
}
