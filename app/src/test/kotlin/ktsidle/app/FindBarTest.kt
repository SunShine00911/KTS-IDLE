package ktsidle.app

import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.KeyStroke
import javax.swing.SwingUtilities
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Where the Esc binding lives (ticket 16).
 *
 * Swing looks a keystroke up in a fixed order — the focused component's `WHEN_FOCUSED` map,
 * then every ancestor's `WHEN_ANCESTOR_OF_FOCUSED_COMPONENT` map, then the window's
 * `WHEN_IN_FOCUSED_WINDOW` map. A parent's `WHEN_FOCUSED` map is never consulted, which is
 * exactly the bug these tests pin. Walking that order needs no window, so the suite stays off
 * the desktop.
 */
class FindBarTest {

    private val escape = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)

    /** The action Swing would run for an Esc pressed in the focused query field. */
    private fun escapeFromQueryField(bar: FindBar): Action? {
        val field = bar.queryFieldView()
        field.getInputMap(JComponent.WHEN_FOCUSED).get(escape)?.let { return field.actionMap.get(it) }
        bar.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(escape)
            ?.let { return bar.actionMap.get(it) }
        return null
    }

    private fun run(action: Action, bar: FindBar) = SwingUtilities.invokeAndWait {
        action.actionPerformed(ActionEvent(bar, ActionEvent.ACTION_PERFORMED, "find-close"))
    }

    @Test
    fun `escape in the query field closes the bar`() {
        var closed = 0
        val bar = FindBar().apply { onClose = { closed++ } }

        val action = requireNotNull(escapeFromQueryField(bar)) {
            "Esc typed in the query field must reach the close action"
        }
        run(action, bar)

        assertEquals(1, closed)
    }

    /** The other half of the same path: an ancestor binding, for when a checkbox has focus. */
    @Test
    fun `escape reaching the bar from a child closes it`() {
        var closed = 0
        val bar = FindBar().apply { onClose = { closed++ } }

        val key = bar.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(escape)
        val action = requireNotNull(bar.actionMap.get(key)) {
            "Esc is not bound on the bar for WHEN_ANCESTOR_OF_FOCUSED_COMPONENT"
        }
        run(action, bar)

        assertEquals(1, closed)
    }

    /**
     * Wrapping is on by default because the alternative is what people notice: IDLE's own
     * `wrapvar` starts `True`, and a search that silently stops at the end of the file reads
     * as "the file has no other match" when it may have plenty above.
     */
    @Test
    fun `the wrap box starts checked and reaches the search options`() {
        val bar = FindBar()

        assertTrue(bar.options().wrap, "wrapping must be the default, like IDLE's wrapvar")

        SwingUtilities.invokeAndWait { bar.wrapBoxView().doClick() }

        assertEquals(false, bar.options().wrap)
    }

    @Test
    fun `up walks to the newest query and down returns to the draft`() {
        val bar = FindBar()
        val field = bar.queryFieldView()
        fun press(code: Int) {
            val key = field.inputMap.get(KeyStroke.getKeyStroke(code, 0))
            val action = requireNotNull(field.actionMap.get(key)) { "key $code is not bound on the query field" }
            action.actionPerformed(ActionEvent(bar, ActionEvent.ACTION_PERFORMED, "test"))
        }
        SwingUtilities.invokeAndWait {
            bar.setQuery("first")
            press(KeyEvent.VK_ENTER)
            bar.setQuery("second")
            press(KeyEvent.VK_ENTER)
            bar.setQuery("")

            press(KeyEvent.VK_UP)
            assertEquals("second", bar.query(), "Up must show the most recent query")
            press(KeyEvent.VK_UP)
            assertEquals("first", bar.query())
            press(KeyEvent.VK_DOWN)
            assertEquals("second", bar.query())
            press(KeyEvent.VK_DOWN)
            assertEquals("", bar.query(), "Down past the newest entry returns to what was being typed")
        }
    }
}
