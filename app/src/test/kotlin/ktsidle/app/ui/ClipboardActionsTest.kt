package ktsidle.app.ui

import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.text.DefaultEditorKit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The guarded clipboard entries (ADR-0069): a refusal must reach the failure seam instead of
 * escaping an event-thread action.
 */
class ClipboardActionsTest {

    @Test
    fun `a clipboard action that throws is handed to the failure seam`() {
        val failures = mutableListOf<Throwable>()
        var reached = false
        val pane = JTextPane()

        SwingUtilities.invokeAndWait {
            pane.actionMap.put(
                DefaultEditorKit.copyAction,
                object : AbstractAction() {
                    override fun actionPerformed(event: ActionEvent) {
                        reached = true
                        error("clipboard busy")
                    }
                }
            )
            pane.guardClipboardActions { failures += it }
            pane.actionMap.get(DefaultEditorKit.copyAction)
                ?.actionPerformed(ActionEvent(pane, ActionEvent.ACTION_PERFORMED, DefaultEditorKit.copyAction))
        }

        assertTrue(reached, "the original action must still run")
        assertEquals(1, failures.size, failures.toString())
        assertTrue(failures.single() is IllegalStateException)
    }

    @Test
    fun `a missing clipboard action is reported instead of doing nothing`() {
        val reported = mutableListOf<Pair<String, Throwable>>()
        val previous = actionFailed
        actionFailed = { name, error -> reported += name to error }
        try {
            val pane = JTextPane()

            SwingUtilities.invokeAndWait { pane.runClipboardAction("no-such-action") }
        } finally {
            actionFailed = previous
        }

        assertEquals(1, reported.size, reported.toString())
        assertEquals("no-such-action", reported.single().first)
        assertTrue(reported.single().second is IllegalStateException)
    }
}
