package ktsidle.app.editor

/**
 * One indentation level, in columns (ADR-0045).
 *
 * The width used to be a constant in [IndentationPolicy] and a second one in [TabStops]; the
 * five places that needed it each restated it. They now read it from here, so "one level
 * deeper" means the same thing to the Enter rule, the Tab key, the backspace stop, block
 * indent and the code-context hint.
 *
 * Three widths, not any number: the rules above treat the width as the *only* meaning of a
 * stop, and an arbitrary value makes "back one level" land somewhere that does not exist in a
 * file using tabs.
 */
class IndentStyle(val width: Int = DEFAULT) {

    /** The string one level is made of. */
    val unit: String get() = " ".repeat(width)

    companion object {
        const val DEFAULT = 4
        val ALLOWED = listOf(2, 4, 8)

        /** A valid style for [width]; anything else falls back to the default. */
        fun of(width: Int): IndentStyle = IndentStyle(if (width in ALLOWED) width else DEFAULT)
    }
}
