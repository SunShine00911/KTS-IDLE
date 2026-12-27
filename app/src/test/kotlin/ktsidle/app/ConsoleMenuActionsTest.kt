package ktsidle.app

import ktsidle.app.ui.actionFailed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities

/** ADR-0070: console context-menu items report a failing body under the label that was clicked. */
class ConsoleMenuActionsTest {

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    @Test
    fun `a failing context menu item is reported under its label`() {
        val failures = mutableListOf<Pair<String, Throwable>>()
        val previous = actionFailed
        actionFailed = { name, error -> failures += name to error }
        try {
            val console = ConsoleView()
            console.onSaveRequested = { error("boom") }

            onEdt {
                assertTrue(console.menu().click("另存为…"))
            }
        } finally {
            actionFailed = previous
        }

        assertEquals(listOf("另存为…"), failures.map { it.first }, failures.toString())
    }
}
