package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ticket 02. The interesting cases are the ones a keyword-plus-indent heuristic would get wrong:
 * a brace inside a string, a brace inside a comment, a block that opens and closes on one line,
 * and a signature that spans lines so the `{` sits alone.
 */
class CodeContextTest {

    private fun headers(text: String, caretLine: Int, maxLines: Int = CodeContext.MAX_LINES): List<CodeContext.Header> =
        CodeContext.headers(text, caretLine, maxLines)

    private fun texts(text: String, caretLine: Int): List<String> = headers(text, caretLine).map { it.text }

    @Test
    fun `four nested blocks give four headers, outermost first`() {
        val text = """
            fun outer() {
                if (a) {
                    for (i in 1..3) {
                        while (b) {
                            line()
                        }
                    }
                }
            }
        """.trimIndent()

        assertEquals(listOf("fun outer()", "if (a)", "for (i in 1..3)", "while (b)"), texts(text, 6))
        assertEquals(listOf(1, 2, 3, 4), headers(text, 6).map { it.depth })
    }

    @Test
    fun `a closing brace leaves its block`() {
        val text = "fun a() {\n    if (b) {\n        x()\n    }\n    y()\n}"

        assertEquals(listOf("fun a()", "if (b)"), texts(text, 3))
        assertEquals(listOf("fun a()"), texts(text, 5))
    }

    @Test
    fun `a brace in a string opens nothing`() {
        val text = "fun a() {\n    val s = \"{\"\n    inside()\n}"

        assertEquals(listOf("fun a()"), texts(text, 3))
    }

    @Test
    fun `a brace in a comment opens nothing`() {
        val text = "fun a() {\n    // {\n    inside()\n}"

        assertEquals(listOf("fun a()"), texts(text, 3))
    }

    @Test
    fun `a block that opens and closes on one line adds no level`() {
        val text = "fun a() {\n    run { x() }\n    inside()\n}"

        assertEquals(listOf("fun a()"), texts(text, 3))
    }

    @Test
    fun `the caret line's own opening brace is not part of its context`() {
        val text = "fun a() {\n    if (b) {\n"

        assertEquals(listOf("fun a()"), texts(text, 2), "the line that opens a block shows its own header")
    }

    @Test
    fun `a multi-line signature names the signature, not the lone brace`() {
        val text = "fun longName(\n    a: Int,\n    b: Int\n) {\n    body()\n}"

        assertEquals(listOf("fun longName"), texts(text, 5))
    }

    @Test
    fun `too many levels are summarized rather than dropped`() {
        val text = (1..20).joinToString("\n") { "    ".repeat(it - 1) + "if (x$it) {" } + "\n" + "    ".repeat(20) + "body()"

        val result = headers(text, 21, maxLines = 5)

        assertEquals(5, result.size)
        assertTrue(result.first().text.startsWith("…（外还有"), result.first().text)
        assertEquals(0, result.first().depth)
        assertEquals("if (x20)", result.last().text)
    }

    @Test
    fun `a top-level line has no context`() {
        assertEquals(emptyList<CodeContext.Header>(), headers("val a = 1\nval b = 2", 1))
        assertEquals(emptyList<CodeContext.Header>(), headers("", 1))
    }

    @Test
    fun `a caret line past the end is clamped, not an error`() {
        val text = "fun a() {\n    inside()\n}"

        assertEquals(listOf("fun a()"), texts(text, 99))
    }

    @Test
    fun `a multi-line literal still advances the line count`() {
        val text = "fun outer() {\n    val raw = \"\"\"\nline\nline\n\"\"\"\n    fun inner() {\n    }\n}\n"

        val headers = CodeContext.headers(text, 7)

        assertEquals(listOf("fun outer()", "fun inner()"), headers.map { it.text })
    }
}
