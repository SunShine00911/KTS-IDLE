package ktsidle.app

import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.JTextPane
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * The call tip without a window (ticket v6-03).
 *
 * Same shape as [CompletionControllerTest]: `JWindow` cannot be built headless, so the view
 * records and the cases assert when a signature is asked for, when a late answer is dropped,
 * and which of the five closing events actually close it. `KtsIdlePanelTest` covers the wiring
 * into the real editor; this covers the rules.
 */
class CallTipControllerTest {

    private class RecordingView : CallTipView {
        var visible = false
        var text: String? = null

        override fun show(anchor: JTextComponent, offset: Int, text: String) {
            visible = true
            this.text = text
        }

        override fun hide() {
            visible = false
            text = null
        }
    }

    private class Queue {
        val calls = mutableListOf<Pair<String, (String?) -> Unit>>()

        fun request(callee: String, answer: (String?) -> Unit) {
            calls += callee to answer
        }

        fun answer(tip: String?, index: Int = calls.lastIndex) = calls[index].second(tip)
    }

    private val view = RecordingView()
    private val queue = Queue()
    private lateinit var field: JTextPane
    private lateinit var controller: CallTipController
    private var ready = true
    private var opened = 0

    @BeforeEach
    fun setUp() {
        field = JTextPane()
        controller = CallTipController(
            field = field,
            canRequest = { ready },
            request = queue::request,
            view = view,
            autoDelayMs = 10,
            onOpen = { opened++ }
        )
    }

    private fun onEdt(block: () -> Unit) = SwingUtilities.invokeAndWait(block)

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

    private fun showTip(at: String, caret: Int = at.length, tip: String? = "fun greet(name: String)") {
        onEdt {
            field.text = at
            field.caretPosition = caret
            controller.forceOpen()
        }
        onEdt { queue.answer(tip) }
    }

    @Test
    fun `Ctrl+backslash asks for the callee before the parenthesis`() {
        showTip("greet(")

        assertEquals(listOf("greet"), queue.calls.map { it.first })
        assertTrue(controller.isShowing)
        assertEquals("fun greet(name: String)", controller.shown)
        assertEquals(1, opened, "opening must tell the completion popup to step aside")
    }

    @Test
    fun `an open parenthesis starts the timer instead of asking at once`() {
        onEdt {
            field.text = "greet"
            field.caretPosition = 5
        }
        type("(")

        assertEquals(0, queue.calls.size, "the typed parenthesis must not ask immediately")
        Thread.sleep(80)
        onEdt { }

        assertEquals(listOf("greet"), queue.calls.map { it.first })
    }

    @Test
    fun `a comma re-asks while the tip is open`() {
        showTip("greet(")
        // One insert per keystroke, which is how the rule is written: the inserted text ends
        // with the trigger character.
        type("\"hi\"")
        type(",")

        assertEquals(2, queue.calls.size, "the argument position changed, so ask again")
        assertEquals("greet", queue.calls[1].first)
        onEdt { queue.answer("fun greet(name: String, times: Int = …)") }

        assertTrue(controller.isShowing)
        assertEquals("fun greet(name: String, times: Int = …)", view.text)
    }

    @Test
    fun `a closing parenthesis hides the tip`() {
        showTip("greet(")
        type(")")

        assertFalse(controller.isShowing)
        assertFalse(view.visible)
        assertNull(controller.shown)
    }

    @Test
    fun `an answer for a callee the caret already left is discarded`() {
        onEdt {
            field.text = "greet("
            field.caretPosition = 6
            controller.forceOpen()
        }
        // The user keeps typing while the request is in flight: different callee position.
        onEdt {
            field.text = "other("
            field.caretPosition = 6
        }
        onEdt { queue.answer("fun greet(name: String)") }

        assertFalse(controller.isShowing)
        assertFalse(view.visible)
    }

    @Test
    fun `a blank answer closes rather than showing an empty window`() {
        showTip("greet(", tip = null)

        assertFalse(controller.isShowing)
        assertFalse(view.visible)
    }

    @Test
    fun `a session that is not ready is not asked`() {
        ready = false
        onEdt {
            field.text = "greet("
            field.caretPosition = 6
            controller.forceOpen()
        }

        assertTrue(queue.calls.isEmpty())
        assertFalse(view.visible)
    }

    @Test
    fun `Esc closes the tip and leaves the key binding as it was`() {
        val original = field.inputMap.get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0))

        showTip("greet(")
        press(KeyEvent.VK_ESCAPE)

        assertFalse(controller.isShowing)
        assertEquals(original, field.inputMap.get(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)))
    }

    @Test
    fun `a caret inside a string is not a query`() {
        onEdt {
            field.text = "\"greet("
            field.caretPosition = 7
            controller.forceOpen()
        }

        assertTrue(queue.calls.isEmpty())
    }
}
