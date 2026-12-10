package ktsidle.app.editor

/**
 * Column arithmetic for indentation (ADR-0017): a tab advances to the next stop, every other
 * character occupies one column.
 *
 * Shared by [IndentationPolicy] and [CaretMotion] so the two cannot drift on what "one level
 * deeper" means — a file indented with tabs has to be understood the same way by the
 * indent-on-Enter rule and by the backspace-to-the-previous-stop rule.
 */
internal object TabStops {

    /**
     * The width used when the caller has none: the shipped default, not a second copy of it.
     * Every real call passes the user's choice from [IndentStyle] (ADR-0045).
     */
    fun width(whitespace: String, stop: Int = IndentStyle.DEFAULT): Int {
        var column = 0
        for (char in whitespace) {
            column = if (char == '\t') column + stop - column % stop else column + 1
        }
        return column
    }

    /**
     * The spaces that carry the caret from just after [prefix] to the next stop (ticket v5-08).
     *
     * This is IDLE's `n - column % n` (`editor.py:1418`). Sitting exactly on a stop pads a
     * whole unit rather than nothing — that is what the expression gives, and it keeps Tab
     * predictable at every column instead of being a special case every `n` columns.
     *
     * [prefix] is the line from its start to the caret, not just whitespace: inside a line the
     * stop is measured from the column the code has reached.
     */
    fun padTo(prefix: String, stop: Int = IndentStyle.DEFAULT): String {
        val column = width(prefix, stop)
        return " ".repeat(stop - column % stop)
    }
}
