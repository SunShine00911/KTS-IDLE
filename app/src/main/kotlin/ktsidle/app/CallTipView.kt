package ktsidle.app

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Font
import java.awt.GraphicsEnvironment
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JWindow
import javax.swing.text.JTextComponent
import ktsidle.app.ui.Palette

/**
 * Where the call tip is painted (ticket v6-03).
 *
 * A single line in a non-focusable `JWindow`. `JToolTip` was rejected: its show/hide timing
 * belongs to Swing, and a tip that appears when the mouse passes over the wrong thing is not
 * the same feature.
 */
internal interface CallTipView {
    fun show(anchor: JTextComponent, offset: Int, text: String)

    fun hide()
}

/** The real window; never constructed headless, so the controller tests stay window-free. */
internal class SwingCallTipView : CallTipView {

    private var window: JWindow? = null
    private var label: JLabel? = null

    override fun show(anchor: JTextComponent, offset: Int, text: String) {
        if (GraphicsEnvironment.isHeadless()) return
        val popup = window ?: createWindow()
        val field = label!!
        val rect = runCatching { anchor.modelToView2D(offset) }.getOrNull() ?: return
        val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        field.text = fit(text, field, bounds.width - WIDTH_MARGIN)
        popup.pack()
        val origin = anchor.locationOnScreen
        val anchorX = origin.x + rect.x.toInt()
        val anchorY = origin.y + rect.y.toInt()
        val x = anchorX.coerceIn(bounds.x, (bounds.x + bounds.width - popup.width).coerceAtLeast(bounds.x))
        val below = anchorY + rect.height.toInt() + GAP
        val y = if (below + popup.height <= bounds.y + bounds.height) below else anchorY - popup.height
        popup.setLocation(x, y.coerceAtLeast(bounds.y))
        popup.isVisible = true
    }

    override fun hide() {
        // Dispose so the popup's native peer does not keep the JVM alive after the window
        // closes; show builds a new popup the next time a tip is needed (ADR-0061).
        window?.dispose()
        window = null
        label = null
    }

    private fun createWindow(): JWindow {
        val tip = JLabel(" ").apply {
            // Fixed on purpose: the tip is a transient popup sized to one line, and a body face
            // wider than the monospace default would reflow it under the caret (v8-03).
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
            border = BorderFactory.createEmptyBorder(3, 8, 3, 8)
            isOpaque = true
            background = Palette.SURFACE_POPUP
        }
        val created = JWindow().apply {
            setFocusableWindowState(false)
            contentPane = JPanel(BorderLayout()).apply {
                background = Palette.BORDER
                border = BorderFactory.createLineBorder(Palette.BORDER_STRONG)
                add(tip, BorderLayout.CENTER)
            }
        }
        window = created
        label = tip
        return created
    }

    /** A signature wider than the screen is truncated; the popup must not run off the edge. */
    private fun fit(text: String, field: JLabel, maxWidth: Int): String {
        if (maxWidth <= 0) return text
        val metrics = field.getFontMetrics(field.font)
        if (metrics.stringWidth(text) <= maxWidth) return text
        var end = text.length
        while (end > 1 && metrics.stringWidth(text.substring(0, end) + "…") > maxWidth) end--
        return text.substring(0, end) + "…"
    }

    private companion object {
        const val GAP = 2
        const val WIDTH_MARGIN = 40
    }
}
