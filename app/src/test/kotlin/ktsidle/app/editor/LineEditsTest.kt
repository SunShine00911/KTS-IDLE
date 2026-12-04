package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Ticket 05: commenting, indenting and whitespace are pure text rules. */
class LineEditsTest {

    @Test
    fun `commenting touches every non-blank line in the selection`() {
        val text = "a = 1\n\nb = 2\n"

        val commented = LineEdits.toggleComment(text, 0, text.length)

        assertEquals("// a = 1\n\n// b = 2\n", commented, "blank lines must not gain a marker")
    }

    @Test
    fun `toggling twice restores the original text`() {
        val text = "if (ready) {\n    go()\n}\n"

        val once = LineEdits.toggleComment(text, 0, text.length)
        val twice = LineEdits.toggleComment(once, 0, once.length)

        assertEquals(text, twice)
    }

    @Test
    fun `only the selected lines are commented`() {
        val text = "keep me\nchange me\nalso keep\n"

        val commented = LineEdits.toggleComment(text, 8, 17)

        assertEquals("keep me\n// change me\nalso keep\n", commented)
    }

    @Test
    fun `only the leading marker is removed when toggling off`() {
        val text = "// leading\n// val x = 1 // trailing\n"

        val uncommented = LineEdits.toggleComment(text, 0, text.length)

        assertEquals("leading\nval x = 1 // trailing\n", uncommented)
    }

    @Test
    fun `a caret with no selection comments its own line`() {
        val text = "first\nsecond\n"

        assertEquals("first\n// second\n", LineEdits.toggleComment(text, 8, 8))
    }

    @Test
    fun `indenting adds one unit to each non-blank line`() {
        val text = "a\n\nb\n"

        assertEquals("    a\n\n    b\n", LineEdits.indent(text, 0, text.length))
    }

    @Test
    fun `outdenting removes at most one unit`() {
        val text = "        eight\n    four\nno indent\n"

        assertEquals("    eight\nfour\nno indent\n", LineEdits.outdent(text, 0, text.length))
    }

    @Test
    fun `trailing whitespace is stripped without touching the line breaks`() {
        val text = "a = 1   \nb\t\t\n\nc = 2\t\n"

        assertEquals("a = 1\nb\n\nc = 2\n", LineEdits.trimTrailingWhitespace(text))
    }

    @Test
    fun `stripping a clean document changes nothing`() {
        val text = "a = 1\nb = 2\n"

        assertEquals(text, LineEdits.trimTrailingWhitespace(text))
    }
}
