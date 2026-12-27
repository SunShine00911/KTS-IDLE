package ktsidle.app.editor

import ktsidle.app.ui.TextSize
import ktsidle.app.ui.actionFailed
import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import javax.swing.ActionMap
import javax.swing.JScrollPane
import javax.swing.JTextPane
import javax.swing.SwingUtilities

/** Ticket 04: revealing a line and marking the diagnostics of a run. */
class ScriptEditorTest {

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    private fun <T> onEdtGet(block: () -> T): T {
        var result: T? = null
        onEdt { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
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

    /** ADR-0043: the point size belongs to the window, not to this editor instance. */
    @Test
    fun `two editors sharing a size zoom together`() {
        val size = TextSize()
        val first = ScriptEditor(size)
        val second = ScriptEditor(size)

        first.adjustFontSize(2)

        assertEquals(TextSize.DEFAULT + 2, second.fontSize, "a zoom in one tab must reach the others")
        assertEquals(first.fontSize, second.fontSize)
    }

    @Test
    fun `an editor created after a zoom opens at that size`() {
        val size = TextSize()
        size.adjust(3)

        assertEquals(TextSize.DEFAULT + 3, ScriptEditor(size).fontSize)
    }

    /** The text was highlighted before the zoom; it still has to grow (ADR-0043). */
    @Test
    fun `text already in the buffer is redrawn at the new size`() {
        val size = TextSize()
        val editor = ScriptEditor(size)
        editor.setText("val answer = 42\nprintln(answer)\n")
        assertEquals(TextSize.DEFAULT, editor.firstRunSize())

        size.adjust(5)

        assertEquals(TextSize.DEFAULT + 5, editor.firstRunSize())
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

    /**
     * Ticket 05: the menu's 「复制」 is what a right-click is usually *for*, and a click that
     * moves the caret collapses the selection before the menu even opens.
     */
    @Test
    fun `a right click inside the selection leaves it selected`() {
        val editor = ScriptEditor()
        editor.setText("abcdefghij")
        onEdt { editor.select(2..6) }

        onEdt { editor.rightClickAt(4) }

        assertEquals("cdefg", editor.selectedText(), "the selection must survive the right-click")
    }

    @Test
    fun `a right click outside the selection moves the caret`() {
        val editor = ScriptEditor()
        editor.setText("abcdefghij")
        onEdt { editor.select(2..6) }

        onEdt { editor.rightClickAt(8) }

        assertEquals("", editor.selectedText(), "clicking elsewhere collapses the old selection")
        assertEquals(8, editor.caretOffset())
    }

    /** The old behaviour, kept: with nothing selected the caret still follows the click. */
    @Test
    fun `a right click with no selection puts the caret there`() {
        val editor = ScriptEditor()
        editor.setText("abcdefghij")

        onEdt { editor.rightClickAt(5) }

        assertEquals(5, editor.caretOffset())
    }

    // ---- centring the caret's line (v11-01) ---------------------------------

    /**
     * A laid-out editor is the only way to observe a scroll, and headless `validate()` is not
     * enough: the panel is never added to a displayable hierarchy, so every level has to lay
     * out its own children. The visible band only exists after the viewport has sized the text
     * pane, which is the third step.
     */
    private fun laidOutEditor(): ScriptEditor {
        val editor = ScriptEditor()
        editor.setText((1..400).joinToString("\n") { "line $it" })
        onEdt {
            editor.setSize(400, 200)
            editor.doLayout()
            val scroll = editor.components.filterIsInstance<JScrollPane>().first()
            scroll.doLayout()
            scroll.viewport.doLayout()
        }
        return editor
    }

    @Test
    fun `Ctrl+L scrolls the caret's line to the middle of the view`() {
        val editor = laidOutEditor()
        val span = onEdtGet { editor.visibleLines() } ?: error("the viewport has no visible band")
        val rows = span.last - span.first

        onEdt {
            editor.placeCaret(380, 1)
            editor.pressKeyCode(KeyEvent.VK_L, control = true)
        }

        val after = onEdtGet { editor.visibleLines() } ?: error("no band after scrolling")
        assertEquals(380 - rows / 2, after.first, "the rule, through the real viewport")
        assertTrue(380 in after.first..after.last, "the caret's line must stay visible: $after")
    }

    @Test
    fun `centring is a no-op when the editor was never laid out`() {
        val editor = ScriptEditor()
        editor.setText((1..400).joinToString("\n") { "line $it" })
        editor.placeCaret(380, 1)

        // No size, no view: the key must do nothing rather than throw out of a viewport of
        // height zero (that is why visibleLines returns null instead of an empty span).
        onEdt { editor.centerInsert() }

        assertEquals(380, editor.caretLine())
    }

    @Test
    fun `a whole-text replacement clears the typing run so later typing is its own step`() {
        val editor = ScriptEditor()
        editor.setText(" ")
        onEdt { editor.type("foo") }
        assertTrue(editor.trimTrailingWhitespace())
        onEdt { editor.type("x") }
        assertEquals("foox", editor.text())

        editor.undo()

        assertEquals("foo", editor.text(), "x must not be merged into the run before the trim")
        editor.undo()
        assertEquals("foo ", editor.text(), "the earlier typing run is still restorable")
    }

    @Test
    fun `two undos after a closer re-indents restore the text exactly`() {
        val editor = ScriptEditor()
        editor.setText("fun f() {\n")
        onEdt {
            editor.moveCaretTo(editor.text().length)
            editor.pressKeyCode(KeyEvent.VK_ENTER)
            editor.type("body()")
            editor.pressKeyCode(KeyEvent.VK_ENTER)
            editor.pressKey('}')
        }
        assertEquals("fun f() {\n\n    body()\n}", editor.text())

        editor.undo()
        assertEquals("fun f() {\n\n    body()\n    ", editor.text(), "one undo gives the line its indent back")

        editor.undo()
        assertEquals("fun f() {\n\n    body()", editor.text(), "undo must remove only what Enter inserted")
    }

    @Test
    fun `shift tab without a selection only removes leading spaces`() {
        val editor = ScriptEditor()
        editor.setText("x = 1")
        onEdt {
            editor.placeCaret(2)
            editor.pressKeyCode(KeyEvent.VK_TAB, shift = true)
        }

        assertEquals("x = 1", editor.text(), "a non-space character is not an indent")
    }

    @Test
    fun `shift tab without a selection removes at most one full indent`() {
        val editor = ScriptEditor()
        editor.setText("        x = 1")
        onEdt {
            editor.placeCaret(10)
            editor.pressKeyCode(KeyEvent.VK_TAB, shift = true)
        }

        assertEquals("    x = 1", editor.text())
    }

    @Test
    fun `editor match marks are capped`() {
        val editor = ScriptEditor()
        editor.setText("a".repeat(5_000))
        editor.showMatches((0 until 5_000).map { it..it })

        assertEquals(2_000, editor.matchRanges().size)
    }

    // ---- ADR-0070: every editor action reports under its name --------------

    private fun captureActionFailures(block: () -> Unit): List<Pair<String, Throwable>> {
        val failures = mutableListOf<Pair<String, Throwable>>()
        val previous = actionFailed
        actionFailed = { name, error -> failures += name to error }
        try {
            block()
        } finally {
            actionFailed = previous
        }
        return failures
    }

    @Test
    fun `a failing bound key action is reported under its action name`() {
        val editor = ScriptEditor()
        editor.onCompleteRequested = { error("boom") }

        val failures = captureActionFailures {
            onEdt { editor.pressKeyCode(KeyEvent.VK_SPACE, control = true) }
        }

        assertEquals(listOf("ktsidle.complete"), failures.map { it.first }, failures.toString())
    }

    @Test
    fun `a failing go-to-line menu item is reported under its label`() {
        val editor = ScriptEditor()
        editor.onGoToLine = { error("boom") }

        val failures = captureActionFailures {
            assertTrue(onEdtGet { editor.clickContextMenuItem("转到行…") })
        }

        assertEquals(listOf("转到行…"), failures.map { it.first }, failures.toString())
    }

    @Test
    fun `context menu forwarding reports a missing target action`() {
        val editor = ScriptEditor()
        val pane = onEdtGet {
            editor.components.filterIsInstance<JScrollPane>().first().viewport.view as JTextPane
        }
        onEdt { pane.actionMap = ActionMap() }

        val failures = captureActionFailures {
            assertTrue(onEdtGet { editor.clickContextMenuItem("复制") })
        }

        assertEquals(listOf("复制"), failures.map { it.first }, failures.toString())
        assertTrue(failures.single().second is IllegalStateException)
    }
}
