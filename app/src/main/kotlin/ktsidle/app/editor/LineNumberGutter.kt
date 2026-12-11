package ktsidle.app.editor

import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Rectangle
import javax.swing.JComponent
import javax.swing.JTextPane
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.BadLocationException
import ktsidle.app.ui.Palette

/**
 * Row header that paints line numbers for a non-wrapping [JTextPane].
 * Positions come from the text view itself, so the numbers stay aligned
 * even if the font's line spacing differs from [java.awt.FontMetrics.height].
 */
class LineNumberGutter(private val textPane: JTextPane) : JComponent() {

    init {
        isOpaque = true
        background = Palette.SURFACE_RECESSED
        foreground = Palette.FAINT
        font = textPane.font.deriveFont(Font.PLAIN, textPane.font.size2D - 1f)
        textPane.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = revalidate()
            override fun removeUpdate(e: DocumentEvent) = revalidate()
            override fun changedUpdate(e: DocumentEvent) = revalidate()
        })
    }

    /**
     * Keeps the numbers one point smaller than the text (ticket 11's Ctrl+wheel).
     *
     * The gutter paints at whatever font it holds, and the y of each number comes from the
     * text view — so a stale font would not misalign the labels, it would leave them visibly
     * smaller than the lines they label, which looks like a rendering bug rather than a choice.
     */
    fun followFont(editorFont: Font) {
        font = editorFont.deriveFont(Font.PLAIN, editorFont.size2D - 1f)
        revalidate()
        repaint()
    }

    override fun getPreferredSize(): Dimension {
        val digits = lineCount().toString().length
        val width = PADDING * 2 + getFontMetrics(font).charWidth('0') * digits
        return Dimension(width, textPane.preferredSize.height)
    }

    override fun paintComponent(g: Graphics) {
        val g2 = g.create()
        try {
            g2.color = background
            g2.fillRect(0, 0, width, height)
            g2.color = foreground
            g2.font = font
            val metrics = g2.fontMetrics
            val clip: Rectangle = g2.clipBounds
            val root = textPane.document.defaultRootElement

            for (line in 0 until root.elementCount) {
                val offset = root.getElement(line).startOffset
                val rectangle = textPane.modelToView2D(offset) ?: continue
                val y = rectangle.y
                if (y + rectangle.height < clip.y) continue
                if (y > clip.y + clip.height) break

                val label = (line + 1).toString()
                val x = width - PADDING - metrics.stringWidth(label)
                g2.drawString(label, x, (y + metrics.ascent).toInt())
            }
        } catch (_: BadLocationException) {
            // The document shrank between layout and paint; the next repaint wins.
        } finally {
            g2.dispose()
        }
    }

    private fun lineCount(): Int = textPane.document.defaultRootElement.elementCount

    private companion object {
        const val PADDING = 8
    }
}
