package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class IndentationPolicyTest {

    private fun indentAfter(text: String): String = IndentationPolicy.indentAfterNewline(text, text.length)

    @Test
    fun `opening a block adds one level`() {
        assertEquals("    ", indentAfter("fun main() {"))
    }

    @Test
    fun `keeps the indentation of the current line`() {
        assertEquals("    ", indentAfter("fun main() {\n    println(1)"))
    }

    @Test
    fun `nested blocks stack`() {
        assertEquals("        ", indentAfter("fun main() {\n    if (ready) {"))
    }

    @Test
    fun `blank line inherits from the last non-blank line`() {
        assertEquals("    ", indentAfter("fun main() {\n"))
        assertEquals("    ", indentAfter("fun main() {\n\n\n"))
    }

    @Test
    fun `whitespace-only line inherits rather than stacking`() {
        assertEquals("    ", indentAfter("fun main() {\n    "))
    }

    @Test
    fun `brace inside a string does not open a block`() {
        assertEquals("", indentAfter("val s = \"{\""))
    }

    @Test
    fun `brace inside a comment does not open a block`() {
        assertEquals("", indentAfter("// {"))
    }

    @Test
    fun `tabs already in the indentation are preserved`() {
        assertEquals("\t    ", indentAfter("\tfun x() {"))
    }

    @Test
    fun `trailing spaces after the brace are ignored`() {
        assertEquals("    ", indentAfter("fun main() {   "))
    }

    @Test
    fun `empty text yields no indentation`() {
        assertEquals("", indentAfter(""))
    }

    @Test
    fun `caret in the middle of a line copies the line indentation`() {
        val text = "    val x = 1 + 1"

        assertEquals("    ", IndentationPolicy.indentAfterNewline(text, 8))
    }
}
