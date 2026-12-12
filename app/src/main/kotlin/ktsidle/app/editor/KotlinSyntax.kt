package ktsidle.app.editor

/**
 * Tokens produced by the editor's own lexer (ADR-0015/ADR-0054). Only categories the
 * highlighter paints are reported; variable names, call names and punctuation stay unstyled.
 */
enum class TokenKind {
    KEYWORD, STRING, CHAR, COMMENT, NUMBER, ANNOTATION,

    /** The name a declaration introduces: `fun greet` → `greet` (IDLE's `DEFINITION` tag). */
    DECLARATION_NAME,

    /** An identifier in a type position: `val x: Map<String, Int>` has three. */
    TYPE_REF,

    /** A type parameter declaration: the `T` in `fun <T> f()`. */
    TYPE_PARAMETER,

    /** A `${…}` inside a string, brace-matched and never re-lexed. */
    STRING_TEMPLATE
}

/**
 * True for tokens that are text rather than syntax: both string kinds, chars and comments.
 *
 * One definition instead of a whitelist in every reader (mask, block scan, indentation): a
 * new literal kind that lands in only three of four copies is exactly the half-old state
 * ADR-0054 warns about.
 */
val TokenKind.isLiteral: Boolean
    get() = this == TokenKind.STRING || this == TokenKind.STRING_TEMPLATE ||
        this == TokenKind.CHAR || this == TokenKind.COMMENT

/** Half-open range `[start, end)` inside the source text. */
data class Token(val start: Int, val end: Int, val kind: TokenKind)

/**
 * A small Kotlin lexer good enough for syntax colouring: comments (nested),
 * strings (regular, raw, escaped) and char literals are recognised first so
 * their contents never leak into keywords or numbers.
 *
 * On top of that it tracks two facts (ADR-0054 decision B): the declaration keyword whose
 * name is still due, and whether a type position is open (`:` / `as` / `is` / a declaration
 * head). An open type carries a bracket depth and "an operand is expected" — counters, not a
 * parse, which is why this stays a lexer while getting declaration and type names right.
 *
 * Known approximations: `${...}` inside strings is not re-lexed as code, a generic
 * receiver (`fun <T> List<T>.first()`) names `List` instead of `first`, and a `typealias`
 * with its own type parameters (`typealias Foo<T> = ...`) does not declare `T` in colour.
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

    /** Keywords that introduce a name worth its own colour (ADR-0054 decision B). */
    internal val DECLARING = setOf("fun", "class", "interface", "object", "typealias")

    fun tokenize(text: String): List<Token> {
        val tokens = ArrayList<Token>()
        var i = 0
        val n = text.length

        // The declaration keyword whose name has not arrived yet. Whitespace does not clear
        // it (`fun\nfoo` is legal); every other character does, which is what makes
        // `object : Runnable` yield a type and not a name. The keyword stays set after its
        // name is taken — `class Box<T>` opens a declaration head *after* the name, while
        // `fun <T> f` opens it before — so `nameTaken` says which of the two is still due.
        var declaring: String? = null
        var nameTaken = false

        // Inside a type position (ADR-0054 decision B); null means code.
        var type: TypePosition? = null

        // Set right after a `typealias` name: the next `=` opens its right-hand side, the one
        // place an `=` starts a type instead of ending one.
        var typealiasRight = false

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

                // Both string forms go through one reader: `"…${x}…"` is split into
                // STRING / STRING_TEMPLATE pieces, `$name` is not (ADR-0054 decision B).
                c == '"' -> {
                    val pieces = stringTokens(text, i)
                    tokens += pieces
                    i = pieces.last().end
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
                    type = null
                    i = scanNumber(text, i)
                    tokens += Token(start, i, TokenKind.NUMBER)
                }

                // `:` opens a type. `?:` and `::` are the two exceptions ADR-0054 lists, and
                // their evidence points opposite ways: the elvis is the character *before*,
                // the reference is the one *after*. `@file:` never reaches here — the
                // annotation token ate it.
                c == ':' -> {
                    val open = type
                    val before = lastNonSpace(text, i)
                    when {
                        before == '?' || before == ':' || (i + 1 < n && text[i + 1] == ':') -> type = null

                        open == null -> {
                            // `object : Runnable` — the colon proves the keyword introduced no
                            // name. Inside a declaration head the colon is a bound instead, and
                            // `fun <T : Comparable<T>> f` must still name `f`.
                            declaring = null
                            type = TypePosition(declHead = 0, oneLine = false)
                        }

                        else -> open.operand()
                    }
                    typealiasRight = false
                    i++
                }

                // `.` continues a dotted type (`Map.Entry`), `?` in a type is nullability and
                // needs no state, and `->` starts a function type's result.
                c == '.' -> {
                    type?.operand()
                    i++
                }

                c == '-' && i + 1 < n && text[i + 1] == '>' -> {
                    type?.operand()
                    i += 2
                }

                c == '(' -> {
                    declaring = null
                    type?.openParen()
                    i++
                }

                c == ')' -> {
                    if (type?.survivesParen() == false) type = null
                    i++
                }

                // A `<` opens a declaration head only straight after a declaring keyword —
                // `fun <T> f` puts it before the name, `class Box<T>` after. Anywhere else it
                // is a comparison, and guessing generic there would paint `if (a < b)` on the
                // first typo.
                c == '<' -> {
                    when {
                        type != null -> type.openAngle()
                        declaring != null -> type = TypePosition(declHead = 1, oneLine = false)
                    }
                    i++
                }

                c == '>' -> {
                    if (type?.survivesAngle() == false) type = null
                    i++
                }

                // A comma separates arguments inside a bracket — angle (`Map<A, B>`) or round
                // (`(Int, Boolean) -> Unit`) — and ends the type at the top level
                // (`f(x: Int, y: Int)`).
                c == ',' -> {
                    declaring = null
                    typealiasRight = false
                    if (type?.survivesComma() == false) type = null
                    i++
                }

                // `=` ends a type — except after a `typealias` name, where it is the one
                // thing that starts one.
                c == '=' -> {
                    declaring = null
                    type = if (type == null && typealiasRight) TypePosition(declHead = 0, oneLine = true) else null
                    typealiasRight = false
                    i++
                }

                c.isWhitespace() -> {
                    // A typealias right-hand side ends at the line break; every other type
                    // may wrap across lines.
                    if (type?.oneLine == true && c == '\n') type = null
                    i++
                }

                c == '}' || c == '{' || c == ';' -> {
                    declaring = null
                    typealiasRight = false
                    type = null
                    i++
                }

                isIdentifierStart(c) -> {
                    val start = i
                    while (i < n && isIdentifierPart(text[i])) i++
                    val word = text.substring(start, i)
                    when {
                        // `as` / `as?` / `is` are the other two ways into a type. The `?` of
                        // `as?` is left to the type itself, where it reads as nullability.
                        word == "as" || word == "is" -> {
                            declaring = null
                            type = TypePosition(declHead = 0, oneLine = false)
                            tokens += Token(start, i, TokenKind.KEYWORD)
                        }

                        // `in` / `out` are the only keywords a type may contain
                        // (`List<out T>`); every other keyword closes the type.
                        word == "in" || word == "out" -> {
                            type?.operand()
                            declaring = null
                            tokens += Token(start, i, TokenKind.KEYWORD)
                        }

                        word in KEYWORDS -> {
                            type = null
                            typealiasRight = false
                            tokens += Token(start, i, TokenKind.KEYWORD)
                            declaring = word.takeIf { it in DECLARING }
                            nameTaken = false
                        }

                        else -> {
                            val kind = type?.takeName()
                            when {
                                kind != null -> tokens += Token(start, i, kind)

                                declaring != null && !nameTaken -> {
                                    tokens += Token(start, i, TokenKind.DECLARATION_NAME)
                                    typealiasRight = declaring == "typealias"
                                    nameTaken = true
                                }

                                else -> type = null
                            }
                        }
                    }
                }

                else -> i++
            }
        }
        return tokens
    }

    /**
     * The tokens of the string literal starting at [from]: one `STRING`, or `STRING` /
     * `STRING_TEMPLATE` pieces when it holds a `${…}` (ADR-0054 decision B). The last
     * token's end is the index just past the closing quote, so the caller resumes there.
     *
     * Pieces are cut, not stacked — a `Token` is a half-open range and the "ordered,
     * non-overlapping" invariant predates this feature; stacking would mean redefining what
     * every other reader does with overlapping ranges.
     *
     * A `${` that never closes falls back to a single `STRING`, the same way an unterminated
     * quote stops at the line break: half-split pieces would be a state no reader knows.
     * The contents of a template are not re-lexed, and a `$name` template has no braces to
     * find, so it stays part of the string.
     */
    private fun stringTokens(text: String, from: Int): List<Token> {
        val end = stringEnd(text, from)
        val raw = text.startsWith("\"\"\"", from)
        val pieces = ArrayList<Token>()
        var segment = from
        var i = from + if (raw) 3 else 1

        while (i < end) {
            val c = text[i]
            when {
                !raw && c == '\\' && i + 1 < end -> i += 2

                c == '$' && i + 1 < end && text[i + 1] == '{' -> {
                    val close = closingBrace(text, i + 2, end)
                    if (close < 0) return listOf(Token(from, end, TokenKind.STRING))
                    if (i > segment) pieces += Token(segment, i, TokenKind.STRING)
                    pieces += Token(i, close, TokenKind.STRING_TEMPLATE)
                    i = close
                    segment = close
                }

                else -> i++
            }
        }
        if (segment < end) pieces += Token(segment, end, TokenKind.STRING)
        return pieces
    }

    /** Index just past the closing quote of the string starting at [from]; the break or the end of text. */
    private fun stringEnd(text: String, from: Int): Int {
        if (text.startsWith("\"\"\"", from)) {
            val close = text.indexOf("\"\"\"", from + 3)
            return if (close >= 0) close + 3 else text.length
        }
        var i = from + 1
        while (i < text.length && text[i] != '"' && text[i] != '\n') {
            i += if (text[i] == '\\' && i + 1 < text.length) 2 else 1
        }
        return if (i < text.length && text[i] == '"') i + 1 else i
    }

    /**
     * Index just past the `}` matching the `${` that ends at [from], searched only within
     * the string ([end]). Depth, not the first `}`: `${ if (a) { 1 } else { 2 } }` closes
     * three braces and only the last one ends the template.
     */
    private fun closingBrace(text: String, from: Int, end: Int): Int {
        var depth = 1
        var i = from
        while (i < end) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i + 1
                }
            }
            i++
        }
        return -1
    }

    /** The closest character before [at] that is not whitespace; a space at the start of the text. */
    private fun lastNonSpace(text: String, at: Int): Char {
        var k = at - 1
        while (k >= 0 && text[k].isWhitespace()) k--
        return if (k >= 0) text[k] else ' '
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
 * "We are inside a type" (ADR-0054 decision B) — the second state dimension the lexer needs,
 * kept out of [KotlinSyntax.tokenize] so that loop stays a loop over characters.
 *
 * [declHead] is the angle depth holding *declared* type parameters: `fun <T>` opens one at
 * depth 1, and only an identifier at exactly that depth, right after `<` or `,`, is a
 * [TokenKind.TYPE_PARAMETER]. Everything else in a type is a [TokenKind.TYPE_REF] — including
 * the use site of a parameter (`fun <T> f(x: T)`), because telling use from declaration needs
 * a symbol table this lexer does not have.
 */
private class TypePosition(private val declHead: Int, val oneLine: Boolean) {

    private var angle = declHead
    private var paren = 0
    private var expectOperand = true
    private var expectParameter = declHead > 0

    /**
     * The kind for an identifier here, or null when it no longer continues the type.
     *
     * A type never puts two operands side by side, so "no operand expected" is what stops
     * `val x: Int` from painting the next line's `println` as a type.
     */
    fun takeName(): TokenKind? {
        if (!expectOperand) return null
        expectOperand = false
        if (!expectParameter) return TokenKind.TYPE_REF
        expectParameter = false
        return TokenKind.TYPE_PARAMETER
    }

    /** Another operand is expected: after `.`, `<`, `,`, `:` (a bound), `->`, `(` and `in`/`out`. */
    fun operand() {
        expectOperand = true
    }

    fun openAngle() {
        angle++
        expectOperand = true
    }

    /** @return false when this `>` closes the type for good (a declaration head's last one). */
    fun survivesAngle(): Boolean {
        angle--
        expectOperand = false
        return angle >= declHead
    }

    fun openParen() {
        paren++
        expectOperand = true
    }

    /** @return false when this `)` closes the parameter list around the type. */
    fun survivesParen(): Boolean {
        if (paren == 0) return false
        paren--
        expectOperand = false
        return true
    }

    /** @return false when this comma ends the type instead of separating arguments. */
    fun survivesComma(): Boolean {
        if (angle == 0 && paren == 0) return false
        if (angle == declHead && paren == 0) expectParameter = true
        expectOperand = true
        return true
    }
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
        if (!token.kind.isLiteral) continue
        for (offset in token.start until minOf(token.end, mask.size)) mask[offset] = true
    }
    return mask
}
