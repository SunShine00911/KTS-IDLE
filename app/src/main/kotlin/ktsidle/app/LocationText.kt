package ktsidle.app

/**
 * Reads a `file.kts:12` (or `file.kts:12:5`) fragment out of plain console text (ticket v4-04).
 *
 * Diagnostics already arrive as structured [JumpTarget]s; this is for the text a user
 * selected or right-clicked, where the only thing available is what is on screen.
 *
 * Deliberately narrow: a `.kts` name, no spaces or brackets, and a line number. Anything
 * looser would turn ordinary output — `ratio 30:40`, a time stamp — into a jump.
 */
internal object LocationText {

    private val PATTERN = Regex("""([^\s"'()\[\]<>]+\.kts):(\d+)(?::(\d+))?""")

    fun find(text: String): JumpTarget? = PATTERN.find(text)?.let { match ->
        JumpTarget(
            path = match.groupValues[1],
            line = match.groupValues[2].toInt(),
            column = match.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()
        )
    }
}
