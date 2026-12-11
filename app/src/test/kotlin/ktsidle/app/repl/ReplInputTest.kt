package ktsidle.app.repl

import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.KeyStroke
import ktsidle.app.CompletionController
import ktsidle.app.CompletionView
import ktsidle.app.ui.TextSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReplInputTest {

    private val submitted = mutableListOf<String>()
    private val input = ReplInput().apply {
        onSubmit = {
            submitted += it
            true
        }
    }

    @Test
    fun `enter submits and clears the field once the core settles`() {
        input.setInput("1 + 1")

        input.pressEnter()

        assertEquals(listOf("1 + 1"), submitted)
        // The text stays visible until the core answers, so a slow first compile does not
        // blank the line the user just typed.
        assertEquals("1 + 1", input.inputText())

        input.settle("1 + 1", incomplete = false)

        assertEquals("", input.inputText())
        assertEquals(">>>", input.promptText())
    }

    @Test
    fun `blank input is ignored`() {
        input.setInput("   ")

        input.pressEnter()

        assertEquals(emptyList<String>(), submitted)
    }

    @Test
    fun `an incomplete fragment keeps its text and asks for more`() {
        input.setInput("fun f() =")
        input.pressEnter()

        input.settle("fun f() =", incomplete = true)

        assertEquals("fun f() =", input.inputText())
        assertEquals("...", input.promptText())
    }

    @Test
    fun `the next fragment is appended to the incomplete one`() {
        input.setInput("fun f() =")
        input.pressEnter()
        input.settle("fun f() =", incomplete = true)

        input.setInput("fun f() =\n42")
        input.pressEnter()
        input.settle("fun f() =\n42", incomplete = false)

        assertEquals(listOf("fun f() =", "fun f() =\n42"), submitted)
        assertEquals("", input.inputText())
        assertEquals(">>>", input.promptText())
    }

    @Test
    fun `an incomplete fragment is not recorded in the history`() {
        input.setInput("fun f() =")
        input.pressEnter()
        input.settle("fun f() =", incomplete = true)
        input.settle("fun f() =", incomplete = false)

        input.historyUp()

        assertEquals("fun f() =", input.inputText(), "nothing should have been recorded")
    }

    @Test
    fun `shift+enter inserts a line break instead of submitting`() {
        input.setInput("val a = 1")

        input.pressShiftEnter()

        assertEquals(emptyList<String>(), submitted)
        assertEquals("val a = 1\n", input.inputText())
    }

    @Test
    fun `the input grows with the text and stops at eight rows`() {
        input.setInput("one")
        assertEquals(1, input.visibleRows())

        input.setInput("one\ntwo\nthree")
        assertEquals(3, input.visibleRows())

        input.setInput((1..12).joinToString("\n"))
        assertEquals(8, input.visibleRows())
    }

    @Test
    fun `up and down walk the submission history`() {
        input.setInput("first")
        input.pressEnter()
        input.settle("first", incomplete = false)
        input.setInput("second")
        input.pressEnter()
        input.settle("second", incomplete = false)

        input.historyUp()
        assertEquals("second", input.inputText())

        input.historyUp()
        assertEquals("first", input.inputText())

        input.historyDown()
        assertEquals("second", input.inputText())
    }

    @Test
    fun `history up keeps an unsent draft`() {
        input.setInput("first")
        input.pressEnter()
        input.settle("first", incomplete = false)
        input.setInput("half typed")

        input.historyUp()
        assertEquals("first", input.inputText())

        input.historyDown()
        assertEquals("half typed", input.inputText())
    }

    @Test
    fun `the history is filtered by the prefix being typed`() {
        listOf("println(1)", "val a = 1", "private val b = 2").forEach {
            input.setInput(it)
            input.pressEnter()
            input.settle(it, incomplete = false)
        }

        input.setInput("pri")
        input.historyUp()
        assertEquals("private val b = 2", input.inputText())

        input.historyDown()
        assertEquals("pri", input.inputText())
    }

    @Test
    fun `a multi-line buffer only browses history from its first line`() {
        input.setInput("first")
        input.pressEnter()
        input.settle("first", incomplete = false)

        input.setInput("aaa\nbbb")
        input.historyUp()
        assertEquals("aaa\nbbb", input.inputText(), "the buffer must survive a caret move")
        assertTrue(input.caretPosition() < "aaa\n".length, "caret stayed on the last line")

        input.setCaret(1)
        input.historyUp()
        assertEquals("first", input.inputText())
    }

    @Test
    fun `a rejected submission keeps the text and skips the history`() {
        val rejecting = ReplInput()
        rejecting.setInput("1 + 1")

        rejecting.pressEnter()

        assertEquals("1 + 1", rejecting.inputText())
        rejecting.historyUp()
        assertEquals("1 + 1", rejecting.inputText(), "nothing should have been recorded")
    }

    @Test
    fun `disabling the input blocks submissions`() {
        input.setInput("1 + 1")
        input.setInputEnabled(false)

        input.pressEnter()

        assertEquals(emptyList<String>(), submitted)
    }

    /** ADR-0043: the prompt and the field are text, so they follow the shared size. */
    @Test
    fun `the input follows the window font size and stays one point under it`() {
        val size = TextSize()
        val shell = ReplInput(size)
        assertEquals(TextSize.DEFAULT - 1, shell.fontSize())

        size.adjust(4)

        assertEquals(TextSize.DEFAULT + 3, shell.fontSize())
    }

    // ---- ADR-0046 §5: the line belongs to the script for a while -------------

    /**
     * The prompt has to change, or an echo of the answer looks exactly like a shell fragment
     * that was evaluated and produced nothing.
     */
    @Test
    fun `waiting for a script changes the prompt and lets the line be typed`() {
        input.setInputEnabled(false)

        input.setWaiting(true)

        assertEquals("?", input.promptText())
        assertTrue(input.isWaiting())

        input.setInput("ada")
        input.pressEnter()

        assertEquals(listOf("ada"), submitted, "the answer never left the line")
        assertEquals("", input.inputText(), "an answer is done the moment it is handed over")
    }

    /** An empty line is the only way to answer `readLine()` with nothing, so it must go out. */
    @Test
    fun `an empty line is a valid answer while waiting`() {
        input.setWaiting(true)

        input.pressEnter()

        assertEquals(listOf(""), submitted, "a blank answer was swallowed")
    }

    @Test
    fun `leaving the waiting state puts the shell prompt back and disables the line`() {
        input.setWaiting(true)

        input.setWaiting(false)

        assertEquals(">>>", input.promptText())
        assertEquals(emptyList<String>(), submitted)
        input.setInput("1 + 1")
        input.pressEnter()
        assertEquals(emptyList<String>(), submitted, "the run is still going; the shell must stay shut")
    }

    @Test
    fun `escape ends the input only while a script is waiting`() {
        var ended = 0
        input.onEndInput = { ended++ }

        input.pressEscape()
        assertEquals(0, ended, "a stray Esc in the shell must do nothing")

        input.setWaiting(true)
        input.pressEscape()
        assertEquals(1, ended)
    }

    /**
     * Ticket v6-02 on the footer: completion is shared with the editor, so the same
     * controller class inserts here. Esc closes the list first; it must not end a script's
     * input as a side effect (ticket v6-02 §5).
     */
    @Test
    fun `completion in the footer inserts and Esc closes only the popup`() {
        var ended = 0
        input.onEndInput = { ended++ }
        val view = RecordingView()
        val controller = CompletionController(
            field = input.textComponent(),
            canRequest = { true },
            request = { _, answer -> answer(listOf("greeting")) },
            keywords = { emptySet() },
            view = view,
            autoDelayMs = 10
        )
        onEdt {
            input.setInput("gre")
            controller.forceOpen()
        }
        assertTrue(controller.isOpen)

        onEdt { pressVia(KeyEvent.VK_ENTER) }
        assertEquals("greeting", input.inputText())
        assertEquals(emptyList<String>(), submitted, "Enter committed the candidate, not the line")

        onEdt {
            input.setWaiting(true)
            controller.forceOpen()
            pressVia(KeyEvent.VK_ESCAPE)
        }

        assertEquals(0, ended, "Esc belongs to the popup while it is open")
        assertEquals("greeting", input.inputText())
        assertTrue(!controller.isOpen)
    }

    /** Presses the key through the field's own bindings, so an overridden action is the one run. */
    private fun pressVia(code: Int) {
        val field = input.textComponent()
        val name = field.inputMap.get(KeyStroke.getKeyStroke(code, 0)) ?: return
        field.actionMap.get(name)?.actionPerformed(ActionEvent(field, ActionEvent.ACTION_PERFORMED, name.toString()))
    }

    private class RecordingView : CompletionView {
        override var onPick: (Int) -> Unit = {}
        override var onSelect: (Int) -> Unit = {}
        var visible = false

        override fun show(anchor: javax.swing.text.JTextComponent, offset: Int, items: List<String>, selected: Int) {
            visible = true
        }

        override fun hide() {
            visible = false
        }
    }

    private fun onEdt(block: () -> Unit) = javax.swing.SwingUtilities.invokeAndWait(block)
}
