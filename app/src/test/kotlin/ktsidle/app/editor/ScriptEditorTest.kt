package ktsidle.app.editor

import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities

/** Ticket 04: revealing a line and marking the diagnostics of a run. */
class ScriptEditorTest {

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    @Test
    fun `colouring never enters the undo history`() {
        val editor = ScriptEditor()

        editor.setText("val answer = 42\nprintln(answer)\n")

        assertTrue(!editor.canUndo(), "syntax colouring must not create undoable edits")
        assertEquals("val answer = 42\nprintln(answer)\n", editor.text())
    }

    @Test
    fun `reveal selects the requested line`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval b = \"s\"\nprintln(b)\n")

        onEdt { editor.reveal(2) }

        assertEquals(2, editor.selectionLine())
        assertEquals("val b = \"s\"", editor.selectedText())
        assertNotNull(editor.revealRange(), "the revealed line should be marked")
    }

    @Test
    fun `reveal at a column starts the selection there`() {
        val editor = ScriptEditor()
        editor.setText("val b = \"s\"\n")

        onEdt { editor.reveal(1, 10) }

        assertEquals("s\"", editor.selectedText(), "selection should start at column 10")
        assertEquals(1, editor.selectionLine())
    }

    @Test
    fun `revealed rows are clamped to the document`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\n")

        onEdt { editor.reveal(99, 3) }

        assertEquals(1, editor.selectionLine())
    }

    @Test
    fun `the reveal mark goes away without touching the text`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval b = 2\n")
        onEdt { editor.reveal(2) }

        onEdt { editor.clearTemporaryMark() }

        assertNull(editor.revealRange())
        assertEquals("val a = 1\nval b = 2\n", editor.text())
        assertTrue(!editor.canUndo(), "marks must never become undoable edits")
    }

    @Test
    fun `compile diagnostics mark each line separately, not one block`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval b: Int = \"s\"\nval c: Int = \"t\"\n")

        onEdt {
            editor.showDiagnostics(
                listOf(
                    ScriptDiagnostic("类型不匹配", line = 2, column = 13),
                    ScriptDiagnostic("类型不匹配", line = 3, column = 13)
                )
            )
        }

        val ranges = editor.errorRanges()
        assertEquals(2, ranges.size, "one mark per diagnostic: $ranges")
        // Line 1 is 9 chars plus '\n'; line 2 starts at 10 and column 13 starts at 22.
        assertEquals(22, ranges[0].first)
        assertTrue(ranges[1].first > ranges[0].last, "the two lines must not be merged: $ranges")
    }

    @Test
    fun `duplicate diagnostics for the same region are marked once`() {
        val editor = ScriptEditor()
        editor.setText("val b: Int = \"s\"\n")

        onEdt {
            editor.showDiagnostics(
                listOf(
                    ScriptDiagnostic("类型不匹配", line = 1, column = 13),
                    ScriptDiagnostic("类型不匹配", line = 1, column = 13)
                )
            )
        }

        assertEquals(1, editor.errorRanges().size)
    }

    @Test
    fun `a new run replaces the marks of the previous one`() {
        val editor = ScriptEditor()
        editor.setText("val b: Int = \"s\"\n")
        onEdt { editor.showDiagnostics(listOf(ScriptDiagnostic("类型不匹配", line = 1, column = 13))) }

        onEdt { editor.showDiagnostics(emptyList()) }

        assertTrue(editor.errorRanges().isEmpty(), "a clean run must clear the old marks")
    }
}
