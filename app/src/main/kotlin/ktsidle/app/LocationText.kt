package ktsidle.app

/**
 * Reads a `file.kts:12` (or `file.kts:12:5`) fragment out of plain console text (ticket v4-04).
 *
 * Diagnostics already arrive as structured [JumpTarget]s; this is for the text a user
 * selected or right-clicked, where the only thing available is what is on screen.
 *
 * Deliberately narrow: a `.kts` name, no spaces or brackets, and a line number. Anything
 * looser would turn ordinary output — `ratio 30:40`, a time stamp — into a jump.
 *
 * Console text is whatever a script printed, so parsing is total (ADR-0063): a number that
 * does not fit an `Int`, or a zero line/column, voids that whole candidate rather than
 * throwing or borrowing half of it; the next candidate may still be a location. The
 * `\d+` runs are not length-capped: a truncated prefix would turn garbage into a link.
 */
internal object LocationText {

    /**
     * The separator in front of a candidate is consumed instead of skipped by the scanner: the
     * engine fails at every non-separator in O(1) instead of retrying the whole token from each
     * offset (which is quadratic on a 100 KB base64 line and freezes the EDT on right-click).
     */
    private val PATTERN = Regex("""(?:^|[\s"'()\[\]<>])([^\s"'()\[\]<>]+\.kts):(\d+)(?::(\d+))?""")

    fun find(text: String): JumpTarget? =
        PATTERN.findAll(text).firstNotNullOfOrNull { match ->
            val line = match.groupValues[2].toIntOrNull() ?: return@firstNotNullOfOrNull null
            val columnText = match.groupValues[3]
            val column = if (columnText.isEmpty()) null else columnText.toIntOrNull() ?: return@firstNotNullOfOrNull null
            if (line < 1 || (column != null && column < 1)) return@firstNotNullOfOrNull null
            JumpTarget(
                path = match.groupValues[1],
                line = line,
                column = column
            )
        }
}
