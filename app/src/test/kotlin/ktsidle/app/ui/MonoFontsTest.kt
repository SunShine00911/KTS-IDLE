package ktsidle.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.awt.Font

/**
 * Ticket v8-03: which families may be offered. The measurement is injected so the rule — two
 * letters of different widths must come out equal — is tested without a font server.
 */
class MonoFontsTest {

    /** Family → (width of `i`, width of `W`), standing in for what the platform reports. */
    private val widths = mapOf(
        "Fixed" to (6f to 6f),
        "Proportional" to (4f to 11f),
        "Nearly" to (6f to 6.5f)
    )

    private fun measure(family: String, letter: Char): Float {
        val (narrow, wide) = widths.getValue(family)
        return if (letter == 'i') narrow else wide
    }

    @Test
    fun `only the families whose two letters are equally wide are offered`() {
        assertEquals(listOf(Font.MONOSPACED, "Fixed"), MonoFonts.of(widths.keys, ::measure))
    }

    @Test
    fun `the logical default is offered even when the platform lists nothing`() {
        assertEquals(listOf(Font.MONOSPACED), MonoFonts.of(emptyList(), ::measure))
    }

    @Test
    fun `a family the platform cannot measure is left out`() {
        val unmeasurable = { _: String, _: Char -> 0f }

        assertEquals(listOf(Font.MONOSPACED), MonoFonts.of(listOf("Ghost"), unmeasurable))
    }

    /**
     * Known limitation, pinned rather than fixed: an icon face has one advance for every glyph,
     * so it measures as fixed and shows up. AWT offers no "has letters" signal, and IDLE's own
     * font list has the same property.
     */
    @Test
    fun `an icon face measures as fixed and is therefore offered`() {
        val icon = { _: String, _: Char -> 9f }

        assertEquals(listOf(Font.MONOSPACED, "Wingdings"), MonoFonts.of(listOf("Wingdings"), icon))
    }
}
