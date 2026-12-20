package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.awt.GraphicsEnvironment
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JList
import javax.swing.JScrollPane
import javax.swing.JWindow
import javax.swing.ListModel
import javax.swing.ListSelectionModel
import javax.swing.text.JTextComponent
import ktsidle.app.ui.Palette

/**
 * Where the completion controller paints its candidates (ticket v6-02).
 *
 * Split from the controller so the logic can be tested with no window at all: a `JWindow`
 * cannot be constructed in a headless test, and the interesting behaviour is "which names,
 * where, and what does Enter insert".
 */
internal interface CompletionView {

    /** The user clicked a row; the controller owns what that means. */
    var onPick: (Int) -> Unit

    /** The user moved the selection with the mouse. */
    var onSelect: (Int) -> Unit

    fun show(anchor: JTextComponent, offset: Int, items: List<String>, selected: Int)

    fun hide()
}

/**
 * The real popup: a `JWindow` holding a scrolling `JList`.
 *
 * Non-focusable on purpose — taking focus would move the caret out of the editor the moment
 * Ctrl+Space is pressed. No icons and no documentation pane: the list is the whole feature.
 */
internal class SwingCompletionView(private val labels: AppText = UiText.current) : CompletionView {

    override var onPick: (Int) -> Unit = {}
    override var onSelect: (Int) -> Unit = {}

    private var window: JWindow? = null
    private var list: JList<String>? = null
    private val model = DefaultListModel<String>()

    override fun show(anchor: JTextComponent, offset: Int, items: List<String>, selected: Int) {
        if (GraphicsEnvironment.isHeadless()) return
        val popup = window ?: createWindow()
        val rect = runCatching { anchor.modelToView2D(offset) }.getOrNull() ?: return
        model.clear()
        items.forEach(model::addElement)
        list!!.apply {
            if (items.isNotEmpty()) {
                selectedIndex = selected.coerceIn(0, items.lastIndex)
                ensureIndexIsVisible(selectedIndex)
            }
        }
        val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
        val metrics = list!!.getFontMetrics(list!!.font)
        val width = (items.maxOfOrNull { metrics.stringWidth(it) } ?: 0) + WIDTH_PADDING
        val height = minOf(items.size, MAX_VISIBLE_ROWS) * metrics.height + HEIGHT_PADDING
        popup.setSize(minOf(width, MAX_WIDTH).coerceAtLeast(MIN_WIDTH), height)
        val origin = anchor.locationOnScreen
        val anchorX = origin.x + rect.x.toInt()
        val anchorY = origin.y + rect.y.toInt()
        val x = anchorX.coerceIn(bounds.x, (bounds.x + bounds.width - popup.width).coerceAtLeast(bounds.x))
        val below = anchorY + rect.height.toInt()
        val y = if (below + popup.height <= bounds.y + bounds.height) below else anchorY - popup.height
        popup.setLocation(x, y.coerceAtLeast(bounds.y))
        popup.isVisible = true
    }

    override fun hide() {
        // Dispose, not just hide: a hidden JWindow keeps its native peer alive, and keeping
        // one around is exactly what stops the JVM from exiting after the main window closes
        // (ADR-0061). The next show builds a fresh one from the same model.
        window?.dispose()
        window = null
        list = null
    }

    private fun createWindow(): JWindow {
        val rows = completionList(model, labels).apply {
            selectionMode = ListSelectionModel.SINGLE_SELECTION
            // Fixed on purpose: the row geometry of the popup is computed from this font, so it
            // does not follow the body face — a wider face would clip the list (v8-03).
            font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 13)
            visibleRowCount = MAX_VISIBLE_ROWS
            addListSelectionListener { if (!it.valueIsAdjusting) onSelect(selectedIndex) }
            addMouseListener(object : MouseAdapter() {
                override fun mouseClicked(event: MouseEvent) {
                    val index = locationToIndex(event.point)
                    if (index < 0) return
                    onSelect(index)
                    if (event.clickCount >= 2) onPick(index)
                }
            })
        }
        val scroller = JScrollPane(rows).apply {
            border = javax.swing.BorderFactory.createLineBorder(Palette.BORDER)
        }
        val created = JWindow().apply {
            // A popup that takes focus would pull the caret out of the text component.
            setFocusableWindowState(false)
            contentPane = scroller
        }
        window = created
        list = rows
        return created
    }

    private companion object {
        const val MAX_VISIBLE_ROWS = 12
        const val MAX_WIDTH = 320
        const val MIN_WIDTH = 90
        const val WIDTH_PADDING = 24
        const val HEIGHT_PADDING = 4
    }
}

/**
 * The candidate list itself, built without a window so its accessible name can be checked
 * headless (v13-03, ADR-0056). The popup adds selection behaviour and geometry on top.
 */
internal fun completionList(model: ListModel<String>, labels: AppText = UiText.current): JList<String> =
    JList(model).apply {
        accessibleContext.accessibleName = labels["completion.listName"]
    }
