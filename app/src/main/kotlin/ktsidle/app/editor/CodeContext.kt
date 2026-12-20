package ktsidle.app.editor

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

/**
 * Ticket 02: which blocks enclose the caret (IDLE's `codecontext.py`).
 *
 * IDLE guesses with indentation plus a keyword list; Kotlin has real braces, so this walks a
 * brace stack instead and only has to know how to skip strings and comments — which
 * [KotlinSyntax] already does.
 *
 * The returned headers are the *enclosing* blocks of the caret line: everything opened before
 * that line began. A `{` on the caret line itself is therefore not part of the context — the
 * line that opens a block usually shows its own header in the editor.
 */
internal object CodeContext {

    /** IDLE's `[CodeContext] maxlines` is 15; more than that is a wall, not a hint. */
    const val MAX_LINES = 15

    /** [depth] is 1 for the outermost block; the view indents by it. */
    data class Header(val depth: Int, val text: String)

    fun headers(
        text: String,
        caretLine: Int,
        maxLines: Int = MAX_LINES,
        labels: AppText = UiText.current
    ): List<Header> {
        if (caretLine <= 1) return emptyList()
        // Only the lines above the caret take part in the context; splitting the whole
        // document on every caret move made a long file pay for its tail each keystroke.
        val lines = linesUpTo(text, caretLine)
        val caretIndex = (caretLine - 1).coerceIn(0, lines.size - 1)
        val stack = enclosingBlocks(text.substring(0, startOfLine(lines, caretIndex)), lines)

        // Keep the innermost levels: they are what the user has lost track of. The outermost
        // ones are summarized rather than dropped, because "there is more above" is information.
        if (stack.size <= maxLines) return stack
        val hidden = stack.size - (maxLines - 1)
        return listOf(Header(depth = 0, text = labels.format("codeContext.more", "…", hidden))) + stack.takeLast(maxLines - 1)
    }

    private fun enclosingBlocks(prefix: String, lines: List<String>): List<Header> {
        val skipped = KotlinSyntax.tokenize(prefix)
            .filter { it.kind.isLiteral }
            .map { it.start until it.end }
        val stack = ArrayDeque<Header>()
        var index = 0
        var literal = 0
        var line = 0
        while (index < prefix.length) {
            if (literal < skipped.size && index >= skipped[literal].first) {
                // A literal can span lines (raw string, block comment): its newlines still
                // advance the line counter, or every later brace gets the wrong header.
                val end = skipped[literal].last + 1
                line = countNewlines(prefix, index, end, line)
                index = end
                literal++
                continue
            }
            when (prefix[index]) {
                '{' -> stack.addLast(Header(stack.size + 1, headerText(lines, line)))
                '}' -> if (stack.isNotEmpty()) stack.removeLast()
                '\n' -> line++
            }
            index++
        }
        return stack.toList()
    }

    private fun countNewlines(text: String, from: Int, end: Int, start: Int): Int {
        var line = start
        for (position in from until end) {
            if (text[position] == '\n') line++
        }
        return line
    }

    /**
     * The text of the block-opening line, without a trailing `{`.
     *
     * A brace on a line of its own belongs to a signature that spans lines
     * (`fun f(\n  a: Int\n) {`), so the useful header is the declaration above, not `)` or the
     * last parameter. The keyword walk is bounded: a runaway `{` in a 300-line function should
     * not pull the `fun` from the top of the file into a one-line hint.
     */
    private fun headerText(lines: List<String>, braceLine: Int): String {
        val own = lines[braceLine].trim()
        if (own.isNotEmpty() && !isContinuation(own)) return strip(own)

        val declaration = ((braceLine - 1) downTo maxOf(0, braceLine - LOOKBACK))
            .map { lines[it].trim() }
            .firstOrNull { DECLARATION.containsMatchIn(it) }
        if (declaration != null) return strip(declaration)

        return ((braceLine - 1) downTo 0)
            .map { lines[it].trim() }
            .firstOrNull { it.isNotEmpty() && !isContinuation(it) }
            ?.let(::strip)
            .orEmpty()
    }

    private fun isContinuation(text: String): Boolean =
        text.startsWith(")") || text.startsWith("]") || text.startsWith("}") ||
            text.startsWith(",") || text.startsWith("->")

    /** `fun f() {` → `fun f()`, `fun f(` → `fun f`. */
    private fun strip(text: String): String =
        text.trimEnd().removeSuffix("{").trimEnd().removeSuffix("(").trimEnd()

    private const val LOOKBACK = 15

    private val DECLARATION = Regex(
        "^(fun|class|object|interface|typealias|val|var|if|for|while|when|try|catch|finally|else|do|init|companion|constructor|get|set)\\b"
    )

    /** Lines 0..[caretLine] of [text], matching `split('\n')` on that prefix. */
    private fun linesUpTo(text: String, caretLine: Int): List<String> {
        val lines = ArrayList<String>(caretLine)
        var from = 0
        while (lines.size < caretLine - 1) {
            val newline = text.indexOf('\n', from)
            if (newline < 0) break
            lines += text.substring(from, newline)
            from = newline + 1
        }
        val newline = text.indexOf('\n', from)
        lines += if (newline < 0) text.substring(from) else text.substring(from, newline)
        return lines
    }

    private fun startOfLine(lines: List<String>, index: Int): Int {
        var offset = 0
        for (line in 0 until index) offset += lines[line].length + 1
        return offset
    }
}
