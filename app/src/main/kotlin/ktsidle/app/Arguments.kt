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

    fun parse(text: String): List<String> = ArgumentScanner(text).scan()
}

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
 * Kept out of the scanner loop for two reasons: the rule is worth naming, and the three
 * conditions would otherwise push the state machine over the complexity threshold that
 * `detekt` uses for hand-written parsers.
 */
private fun startsEscape(text: String, index: Int): Boolean =
    text[index] == '\\' && index + 1 < text.length && isEscapable(text[index + 1])

/** True when the backslash run starting at [index] ends at the active [quote]. */
private fun escapesClosingQuote(text: String, index: Int, quote: Char): Boolean {
    var end = index
    while (end < text.length && text[end] == '\\') end++
    return end < text.length && text[end] == quote
}

/**
 * One pass over [text], one character or quoted-backslash run at a time.
 *
 * The state lives in fields rather than locals so each rule can be its own small function
 * without threading `index`/`quote`/`started` through return values; the loop itself stays
 * a single branch per character, with no `continue` to follow.
 */
private class ArgumentScanner(private val text: String) {
    private val arguments = mutableListOf<String>()
    private val current = StringBuilder()

    // An empty quoted string ("") is a real, empty argument, so "has this argument
    // started" has to be tracked separately from "is the builder empty".
    private var started = false
    private var quote: Char? = null
    private var index = 0

    fun scan(): List<String> {
        while (index < text.length) step()
        flush()
        return arguments
    }

    private fun step() {
        val char = text[index]
        when {
            char == '\\' && quote != null && escapesClosingQuote(text, index, quote!!) -> quotedBackslashes()
            startsEscape(text, index) -> {
                current.append(text[index + 1])
                started = true
                index += 2
            }
            // A backslash that cannot escape anything — a Windows separator, the end of
            // the line — is a character the user typed, so it stays.
            char == '\\' -> {
                current.append(char)
                started = true
                index++
            }
            quote != null -> takeQuoted(char)
            char == '"' || char == '\'' -> {
                quote = char
                started = true
                index++
            }
            char.isWhitespace() -> {
                flush()
                index++
            }
            else -> {
                current.append(char)
                started = true
                index++
            }
        }
    }

    private fun takeQuoted(char: Char) {
        if (char == quote) quote = null else current.append(char)
        index++
    }

    /**
     * Inside quotes a run of backslashes before the closing quote follows the usual pairing
     * rule: the backslashes halve, and an odd one escapes the quote. `"C:\My Docs\"` — with
     * the closing quote escaped — therefore keeps the quote, while a doubled trailing
     * backslash closes the quote and leaves one backslash in the value.
     */
    private fun quotedBackslashes() {
        var end = index
        while (end < text.length && text[end] == '\\') end++
        val count = end - index
        repeat(count / 2) { current.append('\\') }
        started = true
        if (count % 2 == 1) {
            current.append(text[end])
        } else {
            quote = null
        }
        index = end + 1
    }

    private fun flush() {
        if (started) arguments += current.toString()
        current.setLength(0)
        started = false
    }
}
