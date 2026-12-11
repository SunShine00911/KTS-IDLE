package ktsidle.app

import java.awt.Color
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import ktsidle.app.ui.Palette

/**
 * The console's palette, and the two mappers that turn a line or a diagnostic segment into
 * attributes.
 *
 * Apart from [ConsoleView] because colours are not widget assembly: the view decides what is
 * appended and where, this decides how it looks. The colours themselves come from
 * [Palette] — the console is not allowed a private shade of "secondary text".
 */
internal class ConsoleStyles {

    val output = style(Palette.INK)
    val error = style(Palette.DANGER)
    val diagnostic = style(Palette.DANGER)
    val frame = style(Palette.MUTED)
    val frameLibrary = style(Palette.FAINT)
    val input = style(Palette.LINK)
    val notice = style(Palette.MUTED)

    /** The folded middle's stand-in: a control, so it looks like one (ADR-0046 §6). */
    val hint = style(Palette.LINK).apply { StyleConstants.setItalic(this, true) }

    /** Attributes for one line of a run's output. */
    fun forLine(style: ConsoleLineStyle): SimpleAttributeSet = when (style) {
        ConsoleLineStyle.Output -> output
        ConsoleLineStyle.Error -> error
        ConsoleLineStyle.Hint -> hint
    }

    /** Attributes for one segment of a rendered diagnostic: its line's colour, or a link. */
    fun forSegment(line: DiagnosticLine, segment: Segment): SimpleAttributeSet {
        val attributes = SimpleAttributeSet(base(line))
        val target = segment.target ?: return attributes
        StyleConstants.setForeground(attributes, Palette.LINK)
        StyleConstants.setUnderline(attributes, true)
        attributes.addAttribute(JUMP, target)
        return attributes
    }

    /** The colour a diagnostic line's chrome takes: headline, user frame, library frame. */
    fun base(line: DiagnosticLine): SimpleAttributeSet = when {
        line.isLibrary -> frameLibrary
        line.isFrame -> frame
        else -> diagnostic
    }

    private fun style(color: Color) = SimpleAttributeSet().apply { StyleConstants.setForeground(this, color) }

    companion object {
        /** Attribute key identifying a clickable fragment; invisible, never rendered. */
        val JUMP = Any()
    }
}
