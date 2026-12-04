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

    // ---- ticket 11: caret position, zoom and the context menu ---------------

    /** S8 says `Ln 12, Col 5`, so both numbers are 1-based — a 0-based column would be off by one. */
    @Test
    fun `caret position is one based for line and column`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval bb = 2\n")

        onEdt { editor.placeCaret(2, 5) }

        assertEquals(2, editor.caretLine())
        assertEquals(5, editor.caretColumn())
    }

    @Test
    fun `the caret callback fires as the caret moves`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval bb = 2\n")
        val seen = mutableListOf<Pair<Int, Int>>()
        editor.onCaretMoved = { line, column -> seen += line to column }

        onEdt { editor.placeCaret(2, 3) }

        assertTrue(seen.isNotEmpty(), "moving the caret must report a position")
        assertEquals(2 to 3, seen.last())
    }

    @Test
    fun `zooming changes the font and stops at the limits`() {
        val editor = ScriptEditor()
        val start = editor.fontSize

        assertEquals(start + 2, editor.adjustFontSize(2))
        assertEquals(start + 2, editor.fontSize)
        assertEquals(start + 1, editor.adjustFontSize(-1))

        // A clamp must not report a size it did not apply.
        assertEquals(8, editor.adjustFontSize(-999))
        assertEquals(40, editor.adjustFontSize(999))
    }

    @Test
    fun `ctrl wheel zooms and a plain wheel does not`() {
        val editor = ScriptEditor()
        val start = editor.fontSize

        onEdt {
            editor.dispatchWheel(rotation = -1, control = false)
        }
        assertEquals(start, editor.fontSize, "a plain wheel must scroll, not zoom")

        onEdt {
            editor.dispatchWheel(rotation = -1, control = true)
        }
        assertEquals(start + 1, editor.fontSize, "Ctrl+wheel up must enlarge the text")
    }

    @Test
    fun `the context menu offers cut copy paste and go to line`() {
        val editor = ScriptEditor()

        listOf("剪切", "复制", "粘贴", "转到行…").forEach {
            assertTrue(editor.hasContextMenuItem(it), "the context menu has no '$it'")
        }
    }

    @Test
    fun `go to line from the context menu asks the panel`() {
        val editor = ScriptEditor()
        var asked = 0
        editor.onGoToLine = { asked++ }

        assertTrue(editor.clickContextMenuItem("转到行…"))

        assertEquals(1, asked)
    }
}
