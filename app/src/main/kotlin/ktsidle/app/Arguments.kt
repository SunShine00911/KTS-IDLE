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
 * An unterminated quote is closed at the end instead of rejected: input is never wrong,
 * it just has a predictable reading.
 */
object Arguments {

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
                char == '\\' && index + 1 < text.length -> {
                    current.append(text[index + 1])
                    started = true
                    index += 2
                    continue
                }
                // A dangling backslash has nothing to escape; keeping it beats dropping
                // a character the user typed.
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
