package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.MouseEvent
import javax.swing.SwingUtilities

class TabHeaderTest {

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    @Test
    fun `shows the title and takes a new one`() {
        onEdt {
            val header = TabHeader("未命名")
            assertEquals("未命名", header.titleLabel.text)

            header.setTitle("* demo.kts")
            assertEquals("* demo.kts", header.titleLabel.text)
        }
    }

    @Test
    fun `the close button says what it closes`() {
        onEdt {
            val header = TabHeader("demo.kts")

            assertEquals("×", header.closeButton.text)
            assertEquals("关闭 demo.kts", header.closeButton.accessibleContext.accessibleName)

            header.setTitle("* demo.kts")
            assertEquals("关闭 * demo.kts", header.closeButton.accessibleContext.accessibleName)
        }
    }

    @Test
    fun `pressing the close button reports a close`() {
        onEdt {
            val header = TabHeader("demo.kts")
            var closes = 0
            header.onClose = { closes++ }

            header.closeButton.doClick()

            assertEquals(1, closes)
        }
    }

    @Test
    fun `pressing the title selects the tab`() {
        onEdt {
            val header = TabHeader("demo.kts")
            var selects = 0
            header.onSelect = { selects++ }

            // The event a real click delivers; a custom tab component swallows it unless
            // something listens, which is the whole reason onSelect exists.
            header.titleLabel.dispatchEvent(
                MouseEvent(header.titleLabel, MouseEvent.MOUSE_PRESSED, 0L, 0, 1, 1, 1, false, MouseEvent.BUTTON1)
            )

            assertEquals(1, selects)
        }
    }

    @Test
    fun `the header actually contains what it shows`() {
        onEdt {
            val header = TabHeader("demo.kts")

            // A header whose parts were created but never added lays itself out at 8x0 and
            // the tab collapses to a sliver — no exception, no warning, just a missing strip.
            assertTrue(header.components.contains(header.titleLabel))
            assertTrue(header.components.contains(header.closeButton))
            assertTrue(header.preferredSize.height > 0, "the tab strip would collapse: ${header.preferredSize}")
            assertTrue(header.preferredSize.width > header.titleLabel.preferredSize.width)
        }
    }

    @Test
    fun `the close button is not in the tab order`() {
        onEdt {
            val header = TabHeader("demo.kts")

            // Ctrl+W is the keyboard way out; a × that steals Tab would trap focus traversal
            // inside the strip.
            assertTrue(!header.closeButton.isFocusable)
        }
    }
}
