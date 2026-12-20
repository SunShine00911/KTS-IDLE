package ktsidle.app.editor

import ktsidle.app.ui.TextSize
import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import javax.swing.JScrollPane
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

    // ---- ticket 36: undo granularity ---------------------------------------

    @Test
    fun `typing a word is undone in one step`() {
        val editor = ScriptEditor()
        editor.setText("")
        onEdt { "ab".forEach { editor.type(it.toString()) } }

        editor.undo()

        assertEquals("", editor.text(), "one Ctrl+Z should take back the whole word")
    }

    @Test
    fun `redo puts the whole run back`() {
        val editor = ScriptEditor()
        editor.setText("")
        onEdt { "ab".forEach { editor.type(it.toString()) } }

        editor.undo()
        editor.redo()

        assertEquals("ab", editor.text())
    }

    @Test
    fun `a different kind of character starts a new step`() {
        val editor = ScriptEditor()
        editor.setText("")
        onEdt {
            editor.type("a")
            editor.type(" ")
            editor.type("b")
        }

        editor.undo()
        assertEquals("a ", editor.text(), "the space and the word are separate runs")

        editor.undo()
        assertEquals("a", editor.text())

        editor.undo()
        assertEquals("", editor.text())
    }

    @Test
    fun `typing somewhere else starts a new run`() {
        val editor = ScriptEditor()
        editor.setText("")
        onEdt {
            editor.type("ab")
            editor.moveCaretTo(0)
            editor.type("c")
        }

        editor.undo()

        assertEquals("ab", editor.text(), "the caret jump has to break the run")
    }

    @Test
    fun `a region edit is not folded into the typing run`() {
        val editor = ScriptEditor()
        editor.setText("")
        onEdt { editor.type("ab") }
        editor.replaceAll(editor.findMatches("ab", Search.Options()), "cd")

        editor.undo()

        assertEquals("ab", editor.text(), "the replace-all is its own step")
    }

    @Test
    fun `a pasted chunk is not merged with what follows`() {
        val editor = ScriptEditor()
        editor.setText("")
        onEdt {
            editor.type("hello")
            editor.type("x")
        }

        editor.undo()

        assertEquals("hello", editor.text())
    }

    // ---- ticket 35: a closer typed at the start of a line -------------------

    @Test
    fun `a closing brace returns to the column of its block`() {
        val editor = ScriptEditor()
        editor.setText("fun main() {\n    println(1)\n")
        onEdt {
            editor.moveCaretTo(editor.text().length)
            editor.type("    ") // the indentation Enter would have inserted
            editor.pressKey('}')
        }

        assertEquals("fun main() {\n    println(1)\n}", editor.text())
    }

    @Test
    fun `a closing parenthesis returns to the column of the call`() {
        val editor = ScriptEditor()
        editor.setText("val list = listOf(\n    1,\n")
        onEdt {
            editor.moveCaretTo(editor.text().length)
            editor.type("    ")
            editor.pressKey(')')
        }

        assertEquals("val list = listOf(\n    1,\n)", editor.text())
    }

    // ---- ticket 42: Home toggles between the indent and column zero ---------

    @Test
    fun `home toggles between the first non-blank and the line start`() {
        val editor = ScriptEditor()
        editor.setText("        val x = 1")
        onEdt {
            editor.moveCaretTo(17)
            editor.pressKeyCode(KeyEvent.VK_HOME)
            assertEquals(8, editor.caretOffset(), "first press lands after the indent")

            editor.pressKeyCode(KeyEvent.VK_HOME)
            assertEquals(0, editor.caretOffset(), "second press goes to column zero")
        }

        assertEquals("        val x = 1", editor.text(), "Home must not touch the text")
    }

    @Test
    fun `shift home selects back to the first non-blank`() {
        val editor = ScriptEditor()
        editor.setText("        val x = 1")
        onEdt {
            editor.moveCaretTo(17)
            editor.pressKeyCode(KeyEvent.VK_HOME, shift = true)
        }

        assertEquals("val x = 1", editor.selectedText())
        assertEquals(8, editor.caretOffset())
    }

    @Test
    fun `a second shift home takes the selection to the line start`() {
        val editor = ScriptEditor()
        editor.setText("        val x = 1")
        onEdt {
            editor.moveCaretTo(17)
            editor.pressKeyCode(KeyEvent.VK_HOME, shift = true)
            editor.pressKeyCode(KeyEvent.VK_HOME, shift = true)
        }

        assertEquals("        val x = 1", editor.selectedText(), "the anchor never moves")
        assertEquals(0, editor.caretOffset())
    }

    @Test
    fun `ctrl home still goes to the start of the document`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval b = 2\n")
        onEdt {
            editor.moveCaretTo(editor.text().length)
            editor.pressKeyCode(KeyEvent.VK_HOME, control = true)
        }

        assertEquals(0, editor.caretOffset(), "Ctrl+Home is not the key this ticket rebinds")
    }

    // ---- ticket 43: Backspace backs out one indent level --------------------

    @Test
    fun `backspace removes a whole indent level`() {
        val editor = ScriptEditor()
        editor.setText("        val x = 1")
        onEdt {
            editor.moveCaretTo(8)
            editor.pressKeyCode(KeyEvent.VK_BACK_SPACE)
        }

        assertEquals("    val x = 1", editor.text())
        assertEquals(4, editor.caretOffset(), "the caret follows the text back")

        onEdt { editor.pressKeyCode(KeyEvent.VK_BACK_SPACE) }

        assertEquals("val x = 1", editor.text())
    }

    @Test
    fun `one backspace is one undo step`() {
        val editor = ScriptEditor()
        editor.setText("        val x = 1")
        onEdt {
            editor.moveCaretTo(8)
            editor.pressKeyCode(KeyEvent.VK_BACK_SPACE)
        }

        editor.undo()

        assertEquals("        val x = 1", editor.text(), "one press must not need two undos")
    }

    @Test
    fun `backspace after a real character still deletes one character`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\n")
        onEdt {
            editor.moveCaretTo(9)
            editor.pressKeyCode(KeyEvent.VK_BACK_SPACE)
        }

        assertEquals("val a = \n", editor.text(), "the default action has to stay reachable")
    }

    @Test
    fun `backspace with a selection deletes the selection, not the indent`() {
        val editor = ScriptEditor()
        editor.setText("        val x = 1")
        onEdt {
            editor.select(8..11)
            editor.pressKeyCode(KeyEvent.VK_BACK_SPACE)
        }

        assertEquals("        x = 1", editor.text())
    }

    // ---- ticket 44: the bracket pair next to the caret ----------------------

    @Test
    fun `the bracket pair next to the caret is marked on both ends`() {
        val editor = ScriptEditor()
        editor.setText("val a = (1 + 2)")

        onEdt { editor.moveCaretTo(15) }

        assertEquals(listOf(8 until 9, 14 until 15), editor.bracketRanges())
    }

    @Test
    fun `moving away from the bracket clears the marks`() {
        val editor = ScriptEditor()
        editor.setText("val a = (1 + 2)")
        onEdt { editor.moveCaretTo(15) }
        assertEquals(2, editor.bracketRanges().size)

        onEdt { editor.moveCaretTo(5) }

        assertEquals(emptyList<IntRange>(), editor.bracketRanges())
    }

    @Test
    fun `a bracket inside a string is not marked`() {
        val editor = ScriptEditor()
        editor.setText("val s = \"(x)\"")

        onEdt { editor.moveCaretTo(11) }

        assertEquals(emptyList<IntRange>(), editor.bracketRanges())
    }

    @Test
    fun `bracket marks leave the diagnostic marks alone`() {
        val editor = ScriptEditor()
        editor.setText("val a = (1 + 2)\n")
        onEdt { editor.showDiagnostics(listOf(ScriptDiagnostic("boom", line = 1, column = 1))) }
        val diagnostics = editor.errorRanges()

        onEdt { editor.moveCaretTo(15) }

        assertEquals(diagnostics, editor.errorRanges(), "diagnostics survive a caret move")
        assertEquals(2, editor.bracketRanges().size)
    }

    // ---- ticket 45: Alt+/ expands the word before the caret -----------------

    @Test
    fun `alt slash expands the word before the caret`() {
        val editor = ScriptEditor()
        editor.setText("counter count")

        onEdt {
            editor.moveCaretTo(13)
            editor.pressKeyCode(KeyEvent.VK_SLASH, alt = true)
        }

        assertEquals("counter counter", editor.text())
        assertEquals(15, editor.caretOffset(), "the caret ends up after the expanded word")
    }

    @Test
    fun `a second alt slash continues the cycle instead of restarting it`() {
        val editor = ScriptEditor()
        editor.setText("counter count")

        onEdt {
            editor.moveCaretTo(13)
            editor.pressKeyCode(KeyEvent.VK_SLASH, alt = true)
            editor.pressKeyCode(KeyEvent.VK_SLASH, alt = true)
        }

        assertEquals("counter count", editor.text(), "the cycle comes back to what was typed")
    }

    @Test
    fun `expanding a word is one undo step`() {
        val editor = ScriptEditor()
        editor.setText("counter count")
        onEdt {
            editor.moveCaretTo(13)
            editor.pressKeyCode(KeyEvent.VK_SLASH, alt = true)
        }

        editor.undo()

        assertEquals("counter count", editor.text())
    }

    @Test
    fun `expand word leaves the document alone when nothing matches`() {
        val editor = ScriptEditor()
        editor.setText("variable pri")

        onEdt {
            editor.moveCaretTo(12)
            editor.pressKeyCode(KeyEvent.VK_SLASH, alt = true)
        }

        assertEquals("variable pri", editor.text())
        assertTrue(!editor.canUndo(), "a no-op must not add an undo step")
    }

    // ---- ticket 02: the block-context strip ----------------------------------

    @Test
    fun `the strip lists the enclosing blocks of the caret line`() {
        val editor = ScriptEditor()

        onEdt { editor.setText("fun a() {\n    if (b) {\n        x()\n    }\n}") }
        onEdt { editor.placeCaret(editor.text().indexOf("x()")) }

        val shown = onEdtGet { editor.codeContextText() }
        assertEquals("fun a()\n if (b)", shown)
    }

    @Test
    fun `the strip disappears on a top-level line`() {
        val editor = ScriptEditor()

        onEdt { editor.setText("val a = 1\nval b = 2") }
        onEdt { editor.placeCaret(0) }

        assertEquals("", onEdtGet { editor.codeContextText() })
    }

    @Test
    fun `turning the strip off hides it and keeps it off as the caret moves`() {
        val editor = ScriptEditor()

        onEdt { editor.setText("fun a() {\n    x()\n}") }
        onEdt { editor.placeCaret(editor.text().indexOf("x()")) }
        onEdt { editor.setCodeContextVisible(false) }
        onEdt { editor.placeCaret(editor.text().indexOf("a()")) }

        assertEquals("", onEdtGet { editor.codeContextText() })
        assertEquals(false, onEdtGet { editor.codeContextVisible() })
    }

    // ---- ticket v5-07: Esc removes the selection ---------------------------

    /**
     * IDLE's `remove-selection` (`config-keys.def:34`) just drops the `sel` tag; the insert
     * mark stays where it was. Swing has no Esc binding at all, so before this ticket the key
     * fell through to nothing and a selection could only be cleared by clicking elsewhere.
     */
    @Test
    fun `escape clears the selection and leaves the caret where it was`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval b = 2")

        onEdt {
            editor.placeCaret(9)
            editor.pressKeyCode(KeyEvent.VK_HOME, shift = true)
        }
        assertEquals("val a = 1", editor.selectedText(), "the fixture needs a selection to clear")

        onEdt { editor.pressKeyCode(KeyEvent.VK_ESCAPE) }

        assertEquals("", editor.selectedText(), "Esc has to actually drop the selection")
        assertEquals(0, editor.caretOffset(), "the caret stays at the moving end, it does not jump to the anchor")
    }

    @Test
    fun `escape without a selection changes nothing`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1")

        onEdt {
            editor.placeCaret(4)
            editor.pressKeyCode(KeyEvent.VK_ESCAPE)
        }

        assertEquals(4, editor.caretOffset(), "a bare Esc must not move the caret")
        assertEquals("val a = 1", editor.text(), "and must not touch the text")
    }

    // ---- ticket v5-08: Tab inside the line pads to the next stop -----------

    @Test
    fun `tab inside the line pads to the next stop instead of a full unit`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1")

        onEdt {
            editor.placeCaret(9)
            editor.pressKeyCode(KeyEvent.VK_TAB)
        }

        assertEquals("val a = 1   ", editor.text(), "column 9 pads by 3 — a unit would land on 13")
        assertEquals(12, editor.caretOffset())
    }

    @Test
    fun `tab at the line start still adds one indent level`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1")

        onEdt {
            editor.placeCaret(0)
            editor.pressKeyCode(KeyEvent.VK_TAB)
        }

        assertEquals("    val a = 1", editor.text(), "the leading-whitespace branch is unchanged")
    }

    @Test
    fun `tab with a selection still indents the whole region`() {
        val editor = ScriptEditor()
        editor.setText("val a = 1\nval b = 2")

        onEdt {
            editor.pressKeyCode(KeyEvent.VK_A, control = true)
            editor.pressKeyCode(KeyEvent.VK_TAB)
        }

        assertEquals("    val a = 1\n    val b = 2", editor.text(), "a selection indents every line it touches")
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
}
