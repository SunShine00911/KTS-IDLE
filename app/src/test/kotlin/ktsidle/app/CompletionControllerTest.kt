package ktsidle.app

import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.JTextPane
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The completion controller without a window (ticket v6-02).
 *
 * A `JWindow` cannot be built headless, so the view is a recorder: the cases assert which
 * qualifier was asked for, what was shown, when a late answer is dropped, and what Enter
 * inserts. That is the whole contract the popup has with the rest of the window.
 */
class CompletionControllerTest {

    private class RecordingView : CompletionView {
        override var onPick: (Int) -> Unit = {}
        override var onSelect: (Int) -> Unit = {}
        var visible = false
        var items: List<String> = emptyList()
        var selected = 0

        override fun show(anchor: JTextComponent, offset: Int, items: List<String>, selected: Int) {
            visible = true
            this.items = items
            this.selected = selected
        }

        override fun hide() {
            visible = false
        }
    }

    /** Collects the controller's asks and answers them when the test says so. */
    private class Queue {
        val calls = mutableListOf<Pair<String, (List<String>) -> Unit>>()

        fun request(qualifier: String, answer: (List<String>) -> Unit) {
            calls += qualifier to answer
        }

        fun answer(names: List<String>, index: Int = calls.lastIndex) = calls[index].second(names)
    }

    private val view = RecordingView()
    private val queue = Queue()
    private lateinit var field: JTextPane
    private lateinit var controller: CompletionController
    private var ready = true

    @BeforeEach
    fun setUp() {
        field = JTextPane()
        controller = CompletionController(
            field = field,
            canRequest = { ready },
            request = queue::request,
            keywords = { emptySet() },
            view = view,
            autoDelayMs = 10
        )
    }

    private fun onEdt(block: () -> Unit) = SwingUtilities.invokeAndWait(block)

    private fun <T> onEdtGet(block: () -> T): T {
        var result: T? = null
        onEdt { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun type(text: String) = onEdt {
        val at = field.caretPosition
        field.document.insertString(at, text, null)
        field.caretPosition = at + text.length
    }

    private fun press(code: Int) = onEdt {
        val key = KeyStroke.getKeyStroke(code, 0)
        val name = field.inputMap.get(key) ?: return@onEdt
        field.actionMap.get(name)?.actionPerformed(ActionEvent(field, ActionEvent.ACTION_PERFORMED, name.toString()))
    }

    @Test
    fun `Ctrl+Space asks the namespace and shows even one candidate`() {
        onEdt {
            field.text = "gre"
            field.caretPosition = 3
            controller.forceOpen()
        }

        assertEquals(listOf(""), queue.calls.map { it.first })
        onEdt { queue.answer(listOf("greeting")) }

        assertTrue(controller.isOpen)
        assertTrue(view.visible)
        assertEquals(listOf("greeting"), view.items, "Ctrl+Space is 'show me', not 'insert it'")
    }

    @Test
    fun `a dot waits for the delay before asking`() {
        onEdt {
            field.text = "p"
            field.caretPosition = 1
        }
        type(".")

        assertEquals(0, queue.calls.size, "the dot must not ask immediately")
        Thread.sleep(80)
        onEdt { }

        assertEquals(listOf("p"), queue.calls.map { it.first })
    }

    @Test
    fun `typing after the dot re-asks with the new prefix`() {
        onEdt {
            field.text = "p."
            field.caretPosition = 2
            controller.forceOpen()
        }
        onEdt { queue.answer(listOf("name", "age")) }
        assertTrue(controller.isOpen)

        type("n")

        assertEquals(2, queue.calls.size)
        assertEquals("p", queue.calls[1].first)
        onEdt { queue.answer(listOf("name")) }
        assertTrue(controller.isOpen, "an open list narrows instead of disappearing")
        assertEquals(listOf("name"), controller.shown)
    }

    @Test
    fun `a separator closes the list instead of asking for the root namespace`() {
        onEdt {
            field.text = "p."
            field.caretPosition = 2
            controller.forceOpen()
        }
        onEdt { queue.answer(listOf("name", "age")) }
        assertTrue(controller.isOpen)

        type(" ")

        assertEquals(1, queue.calls.size, "a space is not a new identifier query")
        assertFalse(controller.isOpen, "typing a separator ends the member list")
        assertFalse(view.visible)
    }

    @Test
    fun `an empty answer closes the popup`() {
        onEdt {
            field.text = "zz"
            field.caretPosition = 2
            controller.forceOpen()
        }
        onEdt { queue.answer(emptyList()) }

        assertFalse(controller.isOpen)
        assertFalse(view.visible)
    }

    @Test
    fun `an answer that arrives after the caret moved is discarded`() {
        onEdt {
            field.text = "gre"
            field.caretPosition = 3
            controller.forceOpen()
        }
        onEdt { field.caretPosition = 0 }
        onEdt { queue.answer(listOf("greeting")) }

        assertFalse(controller.isOpen)
        assertFalse(view.visible)
    }

    @Test
    fun `a session that is not ready is not asked`() {
        ready = false
        onEdt {
            field.text = "gre"
            field.caretPosition = 3
            controller.forceOpen()
        }

        assertTrue(queue.calls.isEmpty())
        assertFalse(view.visible)
    }

    @Test
    fun `Enter replaces the prefix with the selection`() {
        onEdt {
            field.text = "p."
            field.caretPosition = 2
            controller.forceOpen()
        }
        onEdt { queue.answer(listOf("x", "y")) }
        press(KeyEvent.VK_ENTER)

        assertEquals("p.x", field.text)
        assertFalse(controller.isOpen)
        assertEquals(3, field.caretPosition)
    }

    @Test
    fun `Esc closes and leaves the text alone`() {
        onEdt {
            field.text = "p."
            field.caretPosition = 2
            controller.forceOpen()
        }
        onEdt { queue.answer(listOf("x", "y")) }
        press(KeyEvent.VK_ESCAPE)

        assertEquals("p.", field.text)
        assertFalse(controller.isOpen)
        assertFalse(view.visible)
    }

    @Test
    fun `a caret inside a string is not a query`() {
        onEdt {
            field.text = "\"gre"
            field.caretPosition = 4
            controller.forceOpen()
        }

        assertTrue(queue.calls.isEmpty())
    }

    // ---- v10-04: gaps that live in what the controller sends (ADR-0054 decision C) ----

    /** Puts [text] in the field with the caret at its end, then asks once. */
    private fun askAtEnd(text: String) = onEdt {
        field.text = text
        field.caretPosition = text.length
        controller.forceOpen()
    }

    @Test
    fun `gapNoNamesFromUnrunText`() {
        askAtEnd("val local = 1\nloc")

        assertEquals(listOf(""), queue.calls.map { it.first }, "a bare prefix asks the namespace with an empty qualifier")
        onEdt { queue.answer(listOf("location")) }

        assertEquals(listOf("location"), view.items)
        // The fake plays the session here, so this line documents the boundary rather than
        // guarding it: the popup has no way to learn `local`, the request above is the pin.
        assertFalse("local" in view.items, "a val that never ran is not in the namespace")
    }

    @Test
    fun `gapNoLambdaParameterCandidates`() {
        askAtEnd("""listOf("a").map { it.len""")

        assertEquals(listOf("it"), queue.calls.map { it.first }, "the lambda parameter is sent as a qualifier")
        onEdt { queue.answer(emptyList()) }

        assertFalse(view.visible, "the server has no `it`, so nothing pops up")
    }

    @Test
    fun `gapNoCompletionAfterACallExpression`() {
        askAtEnd("println(listOf(1, 2).fi")

        assertTrue(queue.calls.isEmpty(), "a chain that starts with a call is not a receiver")
        assertFalse(view.visible)
    }

    /**
     * Ticket v7-01 (decision (c) in v6-04): Tab belongs to the open list, and only then.
     *
     * While the popup is on screen it commits the highlighted candidate; once it closes, the
     * key must be the editor's indent again — the binding the controller found is restored,
     * not replaced with a default.
     */
    @Test
    fun `Tab commits the open list and hands the key back to indentation`() {
        var indents = 0
        val tab = KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0)
        onEdt {
            field.inputMap.put(tab, "ktsidle.test.indent")
            field.actionMap.put(
                "ktsidle.test.indent",
                object : AbstractAction() {
                    override fun actionPerformed(e: ActionEvent) {
                        indents++
                    }
                }
            )
            field.text = "p."
            field.caretPosition = 2
            controller.forceOpen()
        }
        onEdt { queue.answer(listOf("x", "y")) }

        press(KeyEvent.VK_TAB)

        assertEquals("p.x", field.text)
        assertEquals(0, indents, "Tab must not indent while the list is on screen")
        assertFalse(controller.isOpen)

        press(KeyEvent.VK_TAB)

        assertEquals(1, indents, "with the list gone, Tab is the editor's indent again")
        assertEquals("p.x", field.text)
    }

    // ---- ADR-0066: editor completion is a recorded replacement --------------

    private fun editorController(
        editor: ktsidle.app.editor.ScriptEditor,
        requests: Queue,
        recorded: RecordingView
    ) = CompletionController(
        field = editor.textComponent(),
        canRequest = { true },
        request = requests::request,
        keywords = { emptySet() },
        view = recorded,
        autoDelayMs = 10,
        replaceRange = { start, length, replacement ->
            editor.replaceCompletion(start, length, replacement)
        }
    )

    @Test
    fun `editor completion undoes as one step and keeps the typed prefix`() {
        val editor = ktsidle.app.editor.ScriptEditor()
        val requests = Queue()
        val recorded = RecordingView()
        val controller = editorController(editor, requests, recorded)
        onEdt {
            editor.setText("...\n")
            editor.moveCaretTo(editor.text().length)
            editor.type("f")
            editor.type("o")
            controller.forceOpen()
        }
        onEdt { requests.answer(listOf("foo")) }
        onEdt { controller.commit(0) }
        assertEquals("...\nfoo", onEdtGet { editor.text() })

        onEdt { editor.undo() }

        assertEquals("...\nfo", onEdtGet { editor.text() }, "one undo must keep the typed prefix")

        onEdt { editor.undo() }

        assertEquals("...\n", onEdtGet { editor.text() }, "the typing run is the next undo step")
    }

    @Test
    fun `a single character completion is not absorbed into later typing`() {
        val editor = ktsidle.app.editor.ScriptEditor()
        val requests = Queue()
        val recorded = RecordingView()
        val controller = editorController(editor, requests, recorded)
        onEdt {
            editor.setText("p.")
            editor.moveCaretTo(editor.text().length)
            controller.forceOpen()
        }
        onEdt { requests.answer(listOf("x")) }
        onEdt { controller.commit(0) }
        assertEquals("p.x", onEdtGet { editor.text() })

        onEdt {
            editor.moveCaretTo(editor.text().length)
            editor.type("y")
        }
        assertEquals("p.xy", onEdtGet { editor.text() })

        onEdt { editor.undo() }

        assertEquals("p.x", onEdtGet { editor.text() }, "undoing y must leave the completion in place")

        onEdt { editor.undo() }

        assertEquals("p.", onEdtGet { editor.text() }, "the completion is its own undo step")
    }
}
