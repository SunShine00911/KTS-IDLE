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

    // ---- ADR-0045: the width is a parameter, not a constant -----------------

    @Test
    fun `at width two opening a block adds two spaces`() {
        assertEquals("  ", IndentationPolicy.indentAfterNewline("fun main() {", 12, IndentStyle(2)))
    }

    @Test
    fun `at width two nested blocks stack two at a time`() {
        val text = "fun main() {\n  if (ready) {"

        assertEquals("    ", IndentationPolicy.indentAfterNewline(text, text.length, IndentStyle(2)))
        // A closer copies the opener's own indentation, so its width argument is the file's,
        // not the setting's: two spaces in, two spaces out.
        assertEquals("  ", IndentationPolicy.indentForCloser("$text\n    ", "$text\n    ".length, '}'))
    }

    @Test
    fun `at width two a tab-indented line ties with two spaces`() {
        val text = "\tif (ready) {"

        assertEquals("\t  ", IndentationPolicy.indentAfterNewline(text, text.length, IndentStyle(2)))
    }

    @Test
    fun `at width eight one level is eight spaces`() {
        assertEquals("        ", IndentationPolicy.indentAfterNewline("fun main() {", 12, IndentStyle(8)))
    }

    // ---- ticket 35: bracket pairing ----------------------------------------

    @Test
    fun `a multi-line argument list continues one level in`() {
        assertEquals("    ", indentAfter("val list = listOf("))
        assertEquals("        ", indentAfter("fun main() {\n    val list = listOf("))
    }

    @Test
    fun `a bracket inside a string does not open a continuation`() {
        assertEquals("", indentAfter("val s = \"listOf(\""))
    }

    @Test
    fun `a closer on its own line falls back to the line that opened the block`() {
        val text = "fun main() {\n    println(1)\n    "

        assertEquals("", IndentationPolicy.indentForCloser(text, text.length, '}'))
    }

    @Test
    fun `a closer inside a nested block uses its own opener`() {
        val text = "fun main() {\n    if (ready) {\n        run()\n        "

        assertEquals("    ", IndentationPolicy.indentForCloser(text, text.length, '}'))
    }

    @Test
    fun `a closing parenthesis aligns with the call, not one level in`() {
        val text = "val list = listOf(\n    1,\n    "

        assertEquals("", IndentationPolicy.indentForCloser(text, text.length, ')'))
    }

    @Test
    fun `a closer with nothing to pair with is left alone`() {
        val text = "val a = 1\n    "

        assertEquals(null, IndentationPolicy.indentForCloser(text, text.length, '}'))
    }

    @Test
    fun `a closer typed after code on the line is left alone`() {
        val text = "fun main() {\n    run("

        assertEquals(null, IndentationPolicy.indentForCloser(text, text.length, '}'))
    }
}
