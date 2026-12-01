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
    fun `unterminated string ends at the line break`() {
        val text = "val a = \"oops\nval b = 2"
        val tokens = KotlinSyntax.tokenize(text)

        assertEquals(TokenKind.STRING, tokens.single { it.start == 8 }.kind)
        assertTrue(tokens.any { it.kind == TokenKind.KEYWORD && it.start == 14 })
    }
}
