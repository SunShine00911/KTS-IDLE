package ktsidle.app

import java.awt.Rectangle

/**
 * Ticket 05: the geometry behind Alt+2 (IDLE's `zoomheight.py`).
 *
 * Height only. Maximizing changes the width too, and on a laptop that is the difference between
 * "a taller window" and "a window reshaped around 16:9". [usable] is the screen area minus the
 * taskbar (`GraphicsEnvironment.getMaximumWindowBounds`), not the screen size — a window whose
 * bottom edge is under the taskbar looks broken.
 *
 * Pure functions so the arithmetic is testable without a display: the caller reads the window's
 * bounds, applies the result, and remembers the old rectangle for the way back.
 */
internal object ZoomHeight {

    /** The same window, full height, keeping its horizontal position and width. */
    fun zoomed(bounds: Rectangle, usable: Rectangle): Rectangle =
        Rectangle(bounds.x, usable.y, bounds.width, usable.height)

    /** Whether [bounds] already fills the usable height, i.e. the toggle is in its "on" state. */
    fun isFullHeight(bounds: Rectangle, usable: Rectangle): Boolean =
        bounds.height == usable.height && bounds.y == usable.y
}
