package ktsidle.app.editor

import java.awt.Point
import javax.swing.JViewport
import javax.swing.text.JTextComponent

/**
 * Which lines the view shows, and how to move it by whole lines (ticket v11-01; IDLE's
 * `getwindowlines` / `yview` pair in `editor.py:1051-1069`).
 *
 * Split out of [ScriptEditor] rather than living there: centring a line is a property of the
 * view, not of the document, and the editor was already at its size limit for `LargeClass`
 * (ADR-0051's reason for pulling collaborators out). [CenterInsert] decides *which* line
 * becomes the top one; this only reads the band and moves it there.
 *
 * Not a component of its own — the scroll pane owns the viewport, and this is the arithmetic
 * that the editor and the tests ask questions of.
 */
class ViewportScroll(private val viewport: JViewport, private val text: JTextComponent) {

    /**
     * The 1-based lines at the two edges of the visible band, or null when there is no band to
     * measure (a viewport of zero height) or no laid-out view (a pane that was never sized).
     *
     * Probed through [JViewport.getViewPosition] rather than from y = 0: a text pane's
     * coordinates start at the top of the *document*, so y = 0 is the first line of the file,
     * not the first line the user can see. IDLE reads the same two edges (`@0,0` and
     * `@0,65535`, both inside the widget).
     */
    fun visibleLines(): IntRange? {
        val height = viewport.height
        if (height <= 0) return null
        val top = viewport.viewPosition.y
        val first = modelAt(top)
        val last = modelAt(top + height - 1)
        // Both edges have to answer, or the band is not a band: one mapping working and the
        // other not means the view is half-laid-out, and a range built from a guess would
        // scroll somewhere arbitrary.
        if (first == null || last == null) return null
        return lineOf(first)..lineOf(last)
    }

    /**
     * Makes [line] the top line. The viewport clamps the request when the document is too short
     * to scroll that far — the same thing Tk's `yview` does with the line `center()` hands it.
     */
    fun scrollLineToTop(line: Int) {
        val document = text.document
        val root = document.defaultRootElement
        if (root.elementCount == 0) return
        val element = root.getElement((line - 1).coerceIn(0, root.elementCount - 1))
        val rect = runCatching { text.modelToView2D(element.startOffset) }.getOrNull() ?: return
        viewport.viewPosition = Point(viewport.viewPosition.x, rect.y.toInt())
    }

    /** Offset under a pixel, or null when the view cannot map it yet. */
    private fun modelAt(y: Int): Int? {
        val offset = runCatching { text.viewToModel2D(Point(0, y)) }.getOrDefault(-1)
        return if (offset < 0) null else offset
    }

    private fun lineOf(offset: Int): Int {
        val root = text.document.defaultRootElement
        return root.getElementIndex(offset.coerceIn(0, text.document.length)) + 1
    }
}
