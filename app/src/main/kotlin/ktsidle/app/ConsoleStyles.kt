package ktsidle.app

import java.awt.Color
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants

/**
 * The console's palette, and the two mappers that turn a line or a diagnostic segment into
 * attributes.
 *
 * Apart from [ConsoleView] because colours are not widget assembly: the view decides what is
 * appended and where, this decides how it looks.
 */
internal class ConsoleStyles {

    val output = style(CLIKE_TEXT)
    val error = style(ERROR)
    val diagnostic = style(ERROR)
    val frame = style(FADED)
    val frameLibrary = style(FAINTER)
    val input = style(LINK)
    val notice = style(FADED)

    /** The folded middle's stand-in: a control, so it looks like one (ADR-0046 §6). */
    val hint = style(LINK).apply { StyleConstants.setItalic(this, true) }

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
        StyleConstants.setForeground(attributes, Color(LINK))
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

    private fun style(rgb: Int) = SimpleAttributeSet().apply { StyleConstants.setForeground(this, Color(rgb)) }

    companion object {
        private const val CLIKE_TEXT = 0x1F1F1F
        private const val ERROR = 0xB3261E
        private const val FADED = 0x6B6B6B
        private const val FAINTER = 0x9A9A9A
        const val LINK = 0x1565C0

        /** Attribute key identifying a clickable fragment; invisible, never rendered. */
        val JUMP = Any()
    }
}
