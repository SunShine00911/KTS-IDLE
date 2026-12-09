package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Rectangle

/**
 * Ticket 05. The arithmetic is the feature; the window is just where the result lands. A case
 * that matters and is easy to get wrong: a usable area that starts below zero (a screen with a
 * menu bar) must move the window down, not stretch it upward off-screen.
 */
class ZoomHeightTest {

    private val usable = Rectangle(0, 30, 1920, 1050)

    @Test
    fun `zooming keeps x and width and takes the usable height`() {
        val zoomed = ZoomHeight.zoomed(Rectangle(100, 200, 800, 400), usable)

        assertEquals(Rectangle(100, 30, 800, 1050), zoomed)
    }

    @Test
    fun `a tall window is shrunk to the usable height, not beyond it`() {
        val zoomed = ZoomHeight.zoomed(Rectangle(0, 0, 1200, 2000), usable)

        assertEquals(1050, zoomed.height)
        assertEquals(30, zoomed.y)
    }

    @Test
    fun `full height is recognized only when the window sits on the usable area`() {
        assertTrue(ZoomHeight.isFullHeight(Rectangle(5, 30, 900, 1050), usable))
        assertFalse(ZoomHeight.isFullHeight(Rectangle(5, 40, 900, 1050), usable), "y is part of it")
        assertFalse(ZoomHeight.isFullHeight(Rectangle(5, 30, 900, 1049), usable))
    }

    @Test
    fun `a window on a second screen uses that screen's usable area`() {
        val second = Rectangle(1920, 0, 1280, 1024)

        assertEquals(Rectangle(2000, 0, 700, 1024), ZoomHeight.zoomed(Rectangle(2000, 300, 700, 500), second))
    }
}
