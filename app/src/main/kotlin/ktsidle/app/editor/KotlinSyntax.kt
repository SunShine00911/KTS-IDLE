package ktsidle.app.editor

/**
 * Tokens produced by the editor's own lexer (ADR-0015). Only categories the
 * highlighter paints are reported; identifiers and punctuation stay unstyled.
 */
enum class TokenKind { KEYWORD, STRING, CHAR, COMMENT, NUMBER, ANNOTATION }

/** Half-open range `[start, end)` inside the source text. */
data class Token(val start: Int, val end: Int, val kind: TokenKind)

/**
 * A small Kotlin lexer good enough for syntax colouring: comments (nested),
 * strings (regular, raw, escaped) and char literals are recognised first so
 * their contents never leak into keywords or numbers.
 *
 * Known approximation: `${...}` inside strings is not re-lexed as code.
 */
object KotlinSyntax {

    /**
     * The keyword set, opened up for completion (ticket v6-02). One table, two readers: the
     * highlighter colours these words, and candidate merging offers them. A second copy in
     * the completion code would be a list that silently drifts.
     */
    internal val KEYWORDS = setOf(
        // Hard keywords
        "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if",
        "in", "interface", "is", "null", "object", "package", "return", "super", "this",
        "throw", "true", "try", "typealias", "typeof", "val", "var", "when", "while",
        // Declaration and modifier keywords that read as code, not as names
        "abstract", "actual", "annotation", "by", "catch", "companion", "const",
        "constructor", "crossinline", "data", "enum", "expect", "external", "field",
        "final", "finally", "get", "import", "infix", "init", "inline", "inner",
        "internal", "lateinit", "noinline", "open", "operator", "out", "override",
        "private", "protected", "public", "reified", "sealed", "set", "suspend",
        "tailrec", "vararg", "where"
    )

    fun tokenize(text: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 0
        val n = text.length

        while (i < n) {
            val c = text[i]
            when {
                c == '/' && i + 1 < n && text[i + 1] == '/' -> {
                    val start = i
                    while (i < n && text[i] != '\n') i++
                    tokens += Token(start, i, TokenKind.COMMENT)
                }

                c == '/' && i + 1 < n && text[i + 1] == '*' -> {
                    val start = i
                    var depth = 0
                    while (i < n) {
                        when {
                            text[i] == '/' && i + 1 < n && text[i + 1] == '*' -> {
                                depth++
                                i += 2
                            }

                            text[i] == '*' && i + 1 < n && text[i + 1] == '/' -> {
                                depth--
                                i += 2
                                if (depth == 0) break
                            }

                            else -> i++
                        }
                    }
                    tokens += Token(start, i, TokenKind.COMMENT)
                }

                c == '"' && text.startsWith("\"\"\"", i) -> {
                    val start = i
                    val close = text.indexOf("\"\"\"", i + 3)
                    i = if (close >= 0) close + 3 else n
                    tokens += Token(start, i, TokenKind.STRING)
                }

                c == '"' -> {
                    val start = i
                    i++
                    while (i < n) {
                        val ch = text[i]
                        when {
                            ch == '\\' && i + 1 < n -> i += 2
                            ch == '"' -> {
                                i++
                                break
                            }

                            ch == '\n' -> break
                            else -> i++
                        }
                    }
                    tokens += Token(start, i, TokenKind.STRING)
                }

                c == '\'' -> {
                    val start = i
                    i++
                    while (i < n) {
                        val ch = text[i]
                        when {
                            ch == '\\' && i + 1 < n -> i += 2
                            ch == '\'' -> {
                                i++
                                break
                            }

                            ch == '\n' -> break
                            else -> i++
                        }
                    }
                    tokens += Token(start, i, TokenKind.CHAR)
                }

                // Backtick identifiers (`fun`) are names, never keywords.
                c == '`' -> {
                    i++
                    while (i < n && text[i] != '`' && text[i] != '\n') i++
                    if (i < n && text[i] == '`') i++
                }

                c == '@' && i + 1 < n && isIdentifierStart(text[i + 1]) -> {
                    val start = i
                    i++
                    while (i < n && isIdentifierPart(text[i])) i++
                    // @file:DependsOn — the use-site target belongs to the annotation
                    if (i < n && text[i] == ':') {
                        i++
                        while (i < n && isIdentifierPart(text[i])) i++
                    }
                    tokens += Token(start, i, TokenKind.ANNOTATION)
                }

                c.isDigit() -> {
                    val start = i
                    i = scanNumber(text, i)
                    tokens += Token(start, i, TokenKind.NUMBER)
                }

                isIdentifierStart(c) -> {
                    val start = i
                    while (i < n && isIdentifierPart(text[i])) i++
                    if (text.substring(start, i) in KEYWORDS) tokens += Token(start, i, TokenKind.KEYWORD)
                }

                else -> i++
            }
        }
        return tokens
    }

    private fun scanNumber(text: String, from: Int): Int {
        var i = from
        val n = text.length

        when {
            text[i] == '0' && i + 1 < n && (text[i + 1] == 'x' || text[i + 1] == 'X') -> {
                i += 2
                while (i < n && (text[i].isHexDigit() || text[i] == '_')) i++
            }

            text[i] == '0' && i + 1 < n && (text[i + 1] == 'b' || text[i + 1] == 'B') -> {
                i += 2
                while (i < n && (text[i].isBinaryDigit() || text[i] == '_')) i++
            }

            else -> {
                while (i < n && (text[i].isDigit() || text[i] == '_')) i++
                // "1..2" is a range, not a decimal literal
                if (i + 1 < n && text[i] == '.' && text[i + 1].isDigit()) {
                    i++
                    while (i < n && (text[i].isDigit() || text[i] == '_')) i++
                }
                if (i < n && (text[i] == 'e' || text[i] == 'E')) {
                    var exponent = i + 1
                    if (exponent < n && (text[exponent] == '+' || text[exponent] == '-')) exponent++
                    if (exponent < n && text[exponent].isDigit()) {
                        i = exponent
                        while (i < n && text[i].isDigit()) i++
                    }
                }
            }
        }

        if (i < n && text[i].lowercaseChar() in charArrayOf('l', 'f', 'd')) i++
        return i
    }

    private fun isIdentifierStart(c: Char) = c.isLetter() || c == '_'

    private fun isIdentifierPart(c: Char) = c.isLetterOrDigit() || c == '_'

    /** Digits of a `0x` literal; the separator `_` is handled by each loop. */
    private fun Char.isHexDigit() = isDigit() || this in 'a'..'f' || this in 'A'..'F'

    /** Digits of a `0b` literal. */
    private fun Char.isBinaryDigit() = this == '0' || this == '1'
}

/**
 * Marks every offset covered by a string, char literal or comment.
 *
 * Bracket pairing needs to know which parentheses are real code. Building the mask from the
 * same [KotlinSyntax.tokenize] the highlighter uses is what keeps colouring, indentation and
 * pairing from disagreeing about whether a `)` is text or syntax.
 */
fun literalMask(text: String): BooleanArray {
    val mask = BooleanArray(text.length)
    for (token in KotlinSyntax.tokenize(text)) {
        if (token.kind != TokenKind.STRING && token.kind != TokenKind.CHAR && token.kind != TokenKind.COMMENT) continue
        for (offset in token.start until minOf(token.end, mask.size)) mask[offset] = true
    }
    return mask
}
