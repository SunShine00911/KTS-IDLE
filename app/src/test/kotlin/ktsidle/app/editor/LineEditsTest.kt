package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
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
    fun `a caret on a leading blank line leaves the text alone`() {
        val text = "\nfoo\n"

        assertEquals(text, LineEdits.toggleComment(text, 0, 0))
        assertEquals(text, LineEdits.indent(text, 0, 0))
        assertEquals(text, LineEdits.outdent(text, 0, 0))
        assertEquals("\n// foo\n", LineEdits.toggleComment(text, 1, 1))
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

    // ---- v8-01: the Format command, which also cleans the end of the file ----

    /** IDLE's `Rstrip`: every line loses its tail, while a blank line inside the file stays. */
    @Test
    fun `the command strips line tails and leaves a blank line inside alone`() {
        val text = "val a = 1  \n\nval b = 2\t\n"

        assertEquals("val a = 1\n\nval b = 2\n", LineEdits.rstrip(text))
        assertEquals(
            "val a = 1  +  2\n",
            LineEdits.rstrip("val a = 1  +  2  \n"),
            "spaces inside the line are the author's, not whitespace to clean"
        )
    }

    /** The half the save policy never did: user endlines are folded down to one. */
    @Test
    fun `the blank lines at the end of the file fold into one`() {
        assertEquals("val a = 1\n", LineEdits.rstrip("val a = 1\n\n\n"))
    }

    /** IDLE's comment says `patchcheck.py` does the same: a newline-only file becomes empty. */
    @Test
    fun `a file of nothing but newlines is emptied`() {
        assertEquals("", LineEdits.rstrip("\n\n\n"))
    }

    /** Same object, so the caller's "nothing changed" check is an identity test, not a diff. */
    @Test
    fun `a clean document comes back as the same object`() {
        val text = "val a = 1\n\nval b = 2\n"
        assertSame(text, LineEdits.rstrip(text))

        val noBreak = "val a = 1\n\nval b = 2"
        assertSame(noBreak, LineEdits.rstrip(noBreak), "a file with no final newline is clean too")
    }

    /** No newline at the end means the file has no "end" to clean: only the tails go. */
    @Test
    fun `a file with no final newline keeps its trailing blank lines`() {
        assertEquals("val a = 1\n\nval b = 2", LineEdits.rstrip("val a = 1  \n\nval b = 2"))
    }
}
