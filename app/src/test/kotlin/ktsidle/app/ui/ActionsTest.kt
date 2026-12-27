package ktsidle.app.ui

import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.ActionMap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** ADR-0068、ADR-0070：动作体的失败带动作名留痕；转发动作缺失或有错也不静默。 */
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

    private fun withFailures(block: (MutableList<Pair<String, Throwable>>) -> Unit): List<Pair<String, Throwable>> {
        val failures = mutableListOf<Pair<String, Throwable>>()
        val previous = actionFailed
        actionFailed = { name, error -> failures += name to error }
        try {
            block(failures)
        } finally {
            actionFailed = previous
        }
        return failures
    }

    @Test
    fun `a missing forwarded action is reported instead of doing nothing`() {
        val failures = withFailures {
            dispatchAction(ActionMap(), "copy-to-clipboard", "复制", ActionEvent(this, ActionEvent.ACTION_PERFORMED, "copy"))
        }

        assertEquals(listOf("复制"), failures.map { it.first }, failures.toString())
        assertTrue(failures.single().second is IllegalStateException)
        assertTrue("copy-to-clipboard" in failures.single().second.message.orEmpty(), failures.single().second.message.orEmpty())
    }

    @Test
    fun `a throwing delegate is reported under the forwarding label`() {
        val map = ActionMap()
        map.put(
            "native",
            object : AbstractAction() {
                override fun actionPerformed(event: ActionEvent) = error("native action failed")
            }
        )

        val failures = withFailures {
            dispatchAction(map, "native", "粘贴", ActionEvent(this, ActionEvent.ACTION_PERFORMED, "native"))
        }

        assertEquals(listOf("粘贴"), failures.map { it.first }, failures.toString())
        assertEquals("native action failed", failures.single().second.message)
    }
}
