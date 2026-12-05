package ktsidle.app

/**
 * Splits a one-line argument string the way a shell user would expect, and no further
 * (ticket 08).
 *
 * Deliberately not a shell parser: no variable expansion, no globbing, no redirection.
 * Only two rules — whitespace separates, quotes protect — plus backslash for the cases a
 * quote cannot express. A shell grammar here would be a liability: the arguments go
 * straight into the handshake, so anything the parser "helpfully" expands becomes a value
 * the user never typed.
 *
 * That last sentence is why the backslash is not a general escape (ticket 23). It only
 * escapes [isEscapable] — a quote or whitespace. Everywhere else, including before another
 * backslash, it is a literal character. A Windows path is the common case: `C:\temp` has
 * to arrive as `C:\temp`, `\\server\share` has to keep both leading separators, and
 * collapsing `\\` into one would make the UNC form impossible to write.
 *
 * An unterminated quote is closed at the end instead of rejected: input is never wrong,
 * it just has a predictable reading.
 */
object Arguments {

    /**
     * The characters a backslash may escape; anything else leaves it a literal.
     *
     * Not including the backslash itself: `\\` is the UNC prefix, and a parser that
     * collapsed it would leave `\\server\share` unwritable.
     */
    private fun isEscapable(char: Char) = char == '"' || char == '\'' || char.isWhitespace()

    /**
     * Whether the backslash at [index] escapes the character after it.
     *
     * Kept out of [parse] for two reasons: the rule is worth naming, and the three
     * conditions would otherwise push the state machine over the complexity threshold that
     * `detekt` uses for hand-written parsers.
     */
    private fun startsEscape(text: String, index: Int): Boolean =
        text[index] == '\\' && index + 1 < text.length && isEscapable(text[index + 1])

    fun parse(text: String): List<String> {
        val arguments = mutableListOf<String>()
        val current = StringBuilder()
        // An empty quoted string ("") is a real, empty argument, so "has this argument
        // started" has to be tracked separately from "is the builder empty".
        var started = false
        var quote: Char? = null
        var index = 0

        fun flush() {
            if (started) arguments += current.toString()
            current.setLength(0)
            started = false
        }

        while (index < text.length) {
            val char = text[index]
            when {
                startsEscape(text, index) -> {
                    current.append(text[index + 1])
                    started = true
                    index += 2
                    continue
                }
                // A backslash that cannot escape anything — a Windows separator, the end of
                // the line — is a character the user typed, so it stays.
                char == '\\' -> {
                    current.append(char)
                    started = true
                }
                quote != null -> if (char == quote) quote = null else current.append(char)
                char == '"' || char == '\'' -> {
                    quote = char
                    started = true
                }
                char.isWhitespace() -> flush()
                else -> {
                    current.append(char)
                    started = true
                }
            }
            index++
        }

        flush()
        return arguments
    }
}
