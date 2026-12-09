package ktsidle.app.editor

/**
 * Where the caret goes for Home and Backspace (ADR-0040, tickets 42-43).
 *
 * Pure string arithmetic on purpose: the editor moves the caret and edits the document, this
 * only says where to land. Keeping it out of the Swing class is what makes the two rules
 * testable without a display.
 */
object CaretMotion {

    /** Delete `[from, to)`: the whitespace between the caret and the previous indent stop. */
    data class BackspacePlan(val from: Int, val to: Int) {
        val length: Int get() = to - from
    }

    /**
     * Home lands on the first non-blank column, and on the line start when it is already
     * there — IDLE's `home_callback` toggles exactly these two, because both are useful and
     * neither is worth its own key.
     *
     * A caret sitting *inside* the indentation counts as "not there yet" and moves right to
     * the first non-blank character, which is what IDLE's column comparison amounts to.
     */
    fun homeTarget(text: String, caret: Int): Int {
        val position = caret.coerceIn(0, text.length)
        val lineStart = lineStartOf(text, position)
        val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
        var firstNonBlank = lineStart
        while (firstNonBlank < lineEnd && (text[firstNonBlank] == ' ' || text[firstNonBlank] == '\t')) {
            firstNonBlank++
        }
        return if (position == firstNonBlank) lineStart else firstNonBlank
    }

    /**
     * Backspace over nothing but whitespace backs out one indentation stop instead of one
     * character (IDLE's `smart_backspace_event`), so leaving a block takes one key press.
     *
     * Returns null whenever the default delete-previous-character action is the right answer:
     * at the start of a line (join with the previous one), or with a real character before
     * the caret.
     *
     * IDLE's version can end up *inserting* spaces, because there a tab is 8 columns wide and
     * an indent level is 4. Here both come from [IndentStyle], and a tab always ends on a
     * stop, so backing out of one lands exactly on the target — the delete alone is enough.
     */
    fun backspacePlan(text: String, caret: Int, stop: Int = IndentStyle.DEFAULT): BackspacePlan? {
        val to = caret.coerceIn(0, text.length)
        val lineStart = lineStartOf(text, to)
        if (to == lineStart) return null

        val prefix = text.substring(lineStart, to)
        if (prefix.any { it != ' ' && it != '\t' }) return null

        val have = TabStops.width(prefix, stop)
        val want = ((have - 1) / stop) * stop
        var kept = prefix.length
        while (kept > 0 && TabStops.width(prefix.substring(0, kept), stop) > want) kept--

        return BackspacePlan(lineStart + kept, to)
    }

    private fun lineStartOf(text: String, offset: Int): Int =
        text.lastIndexOf('\n', offset - 1).let { if (it < 0) 0 else it + 1 }
}
