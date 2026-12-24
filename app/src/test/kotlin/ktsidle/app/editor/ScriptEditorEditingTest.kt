package ktsidle.app.editor

import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.KeyEvent
import javax.swing.SwingUtilities

/** Ticket 36–45, 02, v5-07/08 and the closer fixes: how typing, navigation and aids edit the buffer. */
class ScriptEditorEditingTest {

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    private fun <T> onEdtGet(block: () -> T): T {
        var result: T? = null
        onEdt { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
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
    fun `a single replace is one undo step`() {
        val editor = ScriptEditor()
        editor.setText("foo bar")
        onEdt { editor.replace(0..2, "qux") }

        assertEquals("qux bar", editor.text())

        editor.undo()

        assertEquals("foo bar", editor.text(), "one Ctrl+Z must take the replacement back in one step")
    }

    @Test
    fun `a one character replace is not swallowed by the next keystroke`() {
        val editor = ScriptEditor()
        editor.setText("foo")
        onEdt {
            editor.replace(0..2, "x")
            editor.moveCaretTo(1)
            editor.type("y")
        }

        editor.undo()
        assertEquals("x", editor.text(), "undoing the keystroke must not also undo the replace")

        editor.undo()
        assertEquals("foo", editor.text())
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
}
