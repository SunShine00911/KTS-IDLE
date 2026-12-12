package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The highlighter's seam is `tokenize`: plain text in, ranges out (ADR-0015).
 * Tests never touch styled documents, so they stay fast and headless.
 */
class KotlinSyntaxTest {

    private fun tokensOf(text: String): List<Pair<String, TokenKind>> =
        KotlinSyntax.tokenize(text).map { text.substring(it.start, it.end) to it.kind }

    /**
     * The source text with every token position replaced by its category's letter, the way
     * ki's `KotlinHighlighterTest` reads (ADR-0054 decision C): a mangled or missing mark is
     * visible at its offset, while "assert this offset is blue" would say nothing about the
     * characters next to it. Uncovered characters are kept, so `name` stays `name` (`n` is a
     * number) and a wrong span shows up as the wrong run of letters.
     */
    private fun mnemonicOf(text: String): String {
        val marks = CharArray(text.length) { text[it] }
        for (token in KotlinSyntax.tokenize(text)) {
            for (offset in token.start until token.end) marks[offset] = token.kind.mnemonic
        }
        return String(marks)
    }

    private val TokenKind.mnemonic: Char
        get() = when (this) {
            TokenKind.KEYWORD -> 'k'
            TokenKind.STRING -> 's'
            TokenKind.CHAR -> 'c'
            TokenKind.COMMENT -> 'm'
            TokenKind.NUMBER -> 'n'
            TokenKind.ANNOTATION -> 'a'
            TokenKind.DECLARATION_NAME -> 'D'
            TokenKind.TYPE_REF -> 'T'
            TokenKind.TYPE_PARAMETER -> 'P'
            TokenKind.STRING_TEMPLATE -> '$'
        }

    @Test
    fun `highlights keywords and string literals`() {
        assertEquals(
            listOf("val" to TokenKind.KEYWORD, "\"kts\"" to TokenKind.STRING),
            tokensOf("val name = \"kts\"")
        )
    }

    @Test
    fun `keywords inside line comments are not tokens`() {
        assertEquals(listOf("// val x" to TokenKind.COMMENT), tokensOf("// val x"))
    }

    @Test
    fun `keywords inside raw strings stay part of the string`() {
        val text = "val s = \"\"\"fun not a keyword\"\"\""

        assertEquals(
            listOf("val" to TokenKind.KEYWORD, "\"\"\"fun not a keyword\"\"\"" to TokenKind.STRING),
            tokensOf(text)
        )
    }

    @Test
    fun `block comments nest`() {
        val text = "/* outer /* inner */ still comment */ val x = 1"

        assertEquals(
            listOf(
                "/* outer /* inner */ still comment */" to TokenKind.COMMENT,
                "val" to TokenKind.KEYWORD,
                "1" to TokenKind.NUMBER
            ),
            tokensOf(text)
        )
    }

    @Test
    fun `recognises number literal forms`() {
        val kinds = KotlinSyntax.tokenize("42 0x1F 3.14 1_000L 1e9").map { it.kind }

        assertEquals(List(5) { TokenKind.NUMBER }, kinds)
    }

    @Test
    fun `recognises file annotations including the key`() {
        assertEquals(
            listOf("@file:DependsOn" to TokenKind.ANNOTATION, "\"g:a:1\"" to TokenKind.STRING),
            tokensOf("""@file:DependsOn("g:a:1")""")
        )
    }

    @Test
    fun `char literals are their own kind`() {
        assertEquals(listOf("'x'" to TokenKind.CHAR), tokensOf("'x'"))
    }

    @Test
    fun `escaped quote does not end the string`() {
        assertEquals(listOf("\"a\\\"b\"" to TokenKind.STRING), tokensOf("\"a\\\"b\""))
    }

    @Test
    fun `tokens are ordered non-overlapping and in bounds`() {
        val text = """
            @file:DependsOn("org.slf4j:slf4j-api:2.0.13")
            // 中文注释
            val 数字 = 1_000
            /* 嵌套 /* 块 */ 注释 */
            println("值")
        """.trimIndent()

        val tokens = KotlinSyntax.tokenize(text)

        assertTrue(tokens.isNotEmpty())
        assertTrue(tokens.all { it.start in 0 until it.end && it.end <= text.length })
        tokens.zipWithNext().forEach { (a, b) ->
            assertTrue(a.end <= b.start, "tokens overlap: $a then $b")
        }
    }

    @Test
    fun `the five declaration keywords colour the name that follows`() {
        assertEquals("kkk DDDDD", mnemonicOf("fun greet"))
        assertEquals("kkkkk DDD", mnemonicOf("class Box"))
        assertEquals("kkkkkkkkk DDD", mnemonicOf("interface Box"))
        assertEquals("kkkkkk DDD", mnemonicOf("object Box"))
        assertEquals("kkkkkkkkk DDD", mnemonicOf("typealias Box"))
        assertEquals("kkkk kkkkk DDD", mnemonicOf("enum class Box"))
    }

    @Test
    fun `a colon opens a type position`() {
        assertEquals("kkk DDDDD(name: TTTTTT) = name", mnemonicOf("fun greet(name: String) = name"))
        assertEquals("kkk D(x: TTT) = x", mnemonicOf("fun f(x: Int) = x"))
        assertEquals("kkk x: TTT = maxOf(n)", mnemonicOf("val x: Int = maxOf(1)"))
    }

    @Test
    fun `a comma at the top level ends the type, a newline does not`() {
        assertEquals("kkk D(x: TTT, y: TTT)", mnemonicOf("fun f(x: Int, y: Int)"))
        assertEquals("kkk x:\n    TTT", mnemonicOf("val x:\n    Int"))
        assertEquals("kkk x: TTT\nkkk y = n", mnemonicOf("val x: Int\nval y = 1"))
    }

    @Test
    fun `generic arguments are one type, at every angle depth`() {
        assertEquals("kkk x: TTT<T, T>", mnemonicOf("val x: Map<A, B>"))
        assertEquals("kkk x: TTTT<TTT<T, T>>", mnemonicOf("val x: List<Map<K, V>>"))
    }

    @Test
    fun `a declaration head declares parameters and keeps the name`() {
        assertEquals("kkk <P> DDDDD()", mnemonicOf("fun <T> first()"))
        assertEquals("kkk <P : TTTTTTTTTT<T>> D(x: T)", mnemonicOf("fun <T : Comparable<T>> f(x: T)"))
        // The head comes *after* the name for classes, so the keyword must outlive its name.
        assertEquals("kkkkk DDD<P>", mnemonicOf("class Box<T>"))
        assertEquals("kkkkkkkkk DDD<P>", mnemonicOf("interface Box<E>"))
    }

    @Test
    fun `a less-than that is not a declaration head declares nothing`() {
        assertEquals("kk (a < b) c", mnemonicOf("if (a < b) c"))
    }

    @Test
    fun `a typealias names itself and types everything after the equals sign`() {
        assertEquals(
            "kkkkkkkkk DDDDD = TTT<TTTTTT, TTT>",
            mnemonicOf("typealias Names = Map<String, Int>")
        )
        // The right-hand side is one line: `foo()` on the next line is code, not a type.
        assertEquals("kkkkkkkkk D = TTT\nfoo()", mnemonicOf("typealias X = Int\nfoo()"))
    }

    @Test
    fun `an object without a name hands the colon to the type`() {
        assertEquals("kkkkkk : TTTTTTTT", mnemonicOf("object : Runnable"))
        assertEquals("kkkkkkkkk kkkkkk", mnemonicOf("companion object"))
    }

    @Test
    fun `a function type runs through its parentheses and its arrow`() {
        assertEquals("kkk h: (TTT) -> TTTTTTT", mnemonicOf("val h: (Int) -> Boolean"))
        // A comma inside the type's own parentheses separates parameters, not the type.
        assertEquals("kkk h: (TTT, TTTTTTT) -> TTTT", mnemonicOf("val h: (Int, Boolean) -> Unit"))
    }

    @Test
    fun `a dotted type keeps its qualifier`() {
        assertEquals("kkk x: TTT.TTTTT<T, T>", mnemonicOf("val x: Map.Entry<A, B>"))
    }

    @Test
    fun `as and is open a type, and a question mark there is nullability`() {
        assertEquals("x kk TTTTTT", mnemonicOf("x as String"))
        assertEquals("o kk? TTT", mnemonicOf("o as? Int"))
        assertEquals("kkkk (v) { kk TTT -> n }", mnemonicOf("when (v) { is Int -> 1 }"))
    }

    @Test
    fun `the elvis and the reference operator do not open a type`() {
        assertEquals("kkk y = a ?: b", mnemonicOf("val y = a ?: b"))
        assertEquals("kkk f = ::toInt", mnemonicOf("val f = ::toInt"))
    }

    @Test
    fun `a projection stays part of the type`() {
        assertEquals("kkk x: TTTT<kkk TTTTTT>", mnemonicOf("val x: List<out Number>"))
    }

    @Test
    fun `keywords and colons inside literals are never classified`() {
        assertEquals("kkk s = sssss", mnemonicOf("val s = \"fun\""))
        assertEquals("kkk c = ccc", mnemonicOf("val c = ':'"))
        assertEquals("mmmmmmm", mnemonicOf("// fun:"))
    }

    @Test
    fun `a string template is its own segment`() {
        assertEquals("ssss\$\$\$\$ssss", mnemonicOf("\"abc\${x}def\""))
        assertEquals("sss\$\$\$\$sss", mnemonicOf("\"\"\"\${x}\"\"\""))
    }

    @Test
    fun `an escaped dollar does not open a template`() {
        assertEquals("sssssss", mnemonicOf("\"\\\${x}\""))
        // An escaped quote does not end the string, so the template after it still opens.
        assertEquals("sssss\$\$\$\$s", mnemonicOf("\"a\\\"b\${x}\""))
    }

    @Test
    fun `brace depth decides where a template ends`() {
        assertEquals(
            listOf(
                "\"" to TokenKind.STRING,
                "\${ if (a) { 1 } else { 2 } }" to TokenKind.STRING_TEMPLATE,
                "\"" to TokenKind.STRING
            ),
            tokensOf("\"\${ if (a) { 1 } else { 2 } }\"")
        )
    }

    @Test
    fun `the quotes belong to the outer segments`() {
        assertEquals(listOf("\"", "\${x}", "\""), tokensOf("\"\${x}\"").map { it.first })
    }

    @Test
    fun `an unclosed template leaves the whole string one segment`() {
        assertEquals("sssss", mnemonicOf("\"a\${b"))
    }

    @Test
    fun `a simple dollar name stays part of the string`() {
        assertEquals("ssssssssss", mnemonicOf("\"hi \$name\""))
    }

    @Test
    fun `gap a quote inside a template ends the string early`() {
        // Known approximation (ticket v9-02): the template's contents are not re-lexed, so
        // the outer scan stops at the first unescaped quote it meets — the one opening `"x"`.
        // The order/non-overlap invariant still holds; this pins today's answer, not a goal.
        assertEquals("ssssxsss", mnemonicOf("\"\${\"x\"}\""))
    }

    @Test
    fun `a template counts as literal for the bracket mask`() {
        val text = "val s = \"a\${(1)}\""
        val mask = literalMask(text)

        assertTrue(mask[text.indexOf('(')] && mask[text.indexOf(')')], "parentheses in a template are text")
    }

    @Test
    fun `unterminated string ends at the line break`() {
        val text = "val a = \"oops\nval b = 2"
        val tokens = KotlinSyntax.tokenize(text)

        assertEquals(TokenKind.STRING, tokens.single { it.start == 8 }.kind)
        assertTrue(tokens.any { it.kind == TokenKind.KEYWORD && it.start == 14 })
    }
}
