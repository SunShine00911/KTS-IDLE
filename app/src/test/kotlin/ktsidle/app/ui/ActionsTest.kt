package ktsidle.app.ui

import java.awt.event.ActionEvent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** ADR-0068: an action body's failure names the command it came from instead of escaping. */
class ActionsTest {

    @Test
    fun `a throwing action body is reported under the action name and does not escape`() {
        val failures = mutableListOf<Pair<String, Throwable>>()
        val previous = actionFailed
        actionFailed = { name, error -> failures += name to error }
        try {
            val act = action("放大字号") { error("boom") }

            act.actionPerformed(ActionEvent(act, ActionEvent.ACTION_PERFORMED, "test"))
        } finally {
            actionFailed = previous
        }

        assertEquals(1, failures.size, failures.toString())
        assertEquals("放大字号", failures.single().first)
        assertTrue(failures.single().second is IllegalStateException)
        assertEquals("boom", failures.single().second.message)
    }
}
