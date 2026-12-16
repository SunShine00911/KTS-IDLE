package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.awt.Color
import java.awt.Cursor
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.accessibility.AccessibleContext
import javax.swing.JButton
import javax.swing.JLabel
import javax.swing.JPanel
import ktsidle.app.ui.Palette

/** Grey while the mouse is elsewhere, red once it is over the ×. */
private val CLOSE_IDLE = Palette.MUTED
private val CLOSE_OVER = Palette.DANGER_HOVER

/**
 * What a tab shows of itself: the document's title and the × that closes it (ADR-0031).
 *
 * The tab strip is already the place where tabs are pointed at, so closing belongs there too.
 * `Ctrl+W` and `文件 → 关闭标签` remain for people who never leave the keyboard, but a tab with
 * no × asks everyone else to learn a shortcut to do the obvious thing.
 *
 * The × is a button rather than a label with a click listener because it has to answer a
 * mouse that is only passing over it (the rollover colour) and announce itself to assistive
 * technology as "关闭 <title>".
 */
internal class TabHeader(title: String, private val labels: AppText = UiText.current) :
    JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)) {

    val titleLabel = JLabel(title)

    /**
     * A small mark for "the live session belongs to this document" (ADR-0032). It answers a
     * different question than the dirty `*`: not "does this need saving" but "are the REPL
     * variables on screen this file's".
     *
     * Decorative, so it stays out of the accessibility tree (ADR-0056): returning a null
     * context is the same boundary a null-context JComponent gets, without changing the glyph.
     */
    val sessionMark: JLabel = object : JLabel("▲") {
        override fun getAccessibleContext(): AccessibleContext? = null
    }.apply {
        font = font.deriveFont(Font.PLAIN, 8f)
        foreground = Palette.LINK
        toolTipText = labels["tab.sessionOwnerTooltip"]
        isVisible = false
    }

    val closeButton = JButton("×").apply {
        isFocusable = false
        isBorderPainted = false
        isContentAreaFilled = false
        isOpaque = false
        toolTipText = labels["tab.closeTooltip"]
        foreground = CLOSE_IDLE
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        // A tab strip whose × only reacts once pressed feels dead; the colour is the only
        // affordance a 16-pixel glyph can carry.
        model.addChangeListener { foreground = if (model.isRollover) CLOSE_OVER else CLOSE_IDLE }
        addActionListener { onClose() }
    }

    /** Fired by the ×. The panel decides what closing means (unsaved edits still ask). */
    var onClose: () -> Unit = {}

    /**
     * Pressing anywhere else on the header selects the tab. Without this a custom tab
     * component swallows the press `JTabbedPane` would otherwise treat as a click on the
     * tab, and the strip stops responding to the first thing everyone tries.
     */
    var onSelect: () -> Unit = {}

    init {
        isOpaque = false
        add(sessionMark)
        add(titleLabel)
        add(closeButton)
        val selectOnPress = object : MouseAdapter() {
            override fun mousePressed(event: MouseEvent) = onSelect()
        }
        addMouseListener(selectOnPress)
        titleLabel.addMouseListener(selectOnPress)
        setTitle(title)
    }

    fun setSessionOwner(owner: Boolean) {
        sessionMark.isVisible = owner
    }

    fun setTitle(title: String) {
        titleLabel.text = title
        closeButton.accessibleContext.accessibleName = labels.format("tab.closeName", title)
    }

}
