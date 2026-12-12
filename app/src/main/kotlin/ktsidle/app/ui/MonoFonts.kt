package ktsidle.app.ui

import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.font.FontRenderContext

/**
 * The families this window may draw its body text in (ticket v8-03).
 *
 * Only monospaced ones, because three things assume that: a tab stop is a column, the block
 * context strip is padded to line up with the code under it, and the gutter's numbers share
 * the text's metrics. Offering a proportional face would make all three lie, and fixing them
 * is a different design (column meaning), not a font list.
 *
 * [of] takes the measurement as a parameter so the rule is testable without a font server;
 * [families] is the real list.
 */
object MonoFonts {

    /**
     * What the combo offers: the logical [Font.MONOSPACED] first — it is the default and the
     * fallback — then every installed family whose `i` and `W` come out the same width,
     * alphabetically.
     *
     * An icon face (Wingdings, Marlett) measures as fixed too and therefore appears: AWT has
     * no way to say "this family has no letters". IDLE's own `FontPage` lists the whole
     * installed set, so ours is still the shorter list, and a face the user went looking for
     * by name is a deliberate choice.
     */
    val families: List<String> by lazy { of(installed(), ::advance) }

    /**
     * The rule itself. A width of zero means the platform could not measure that family, so it
     * is not offered: a row that cannot draw would be worse than a shorter list.
     */
    fun of(names: Collection<String>, advance: (String, Char) -> Float): List<String> {
        val monospaced = names.filter { family ->
            val narrow = advance(family, 'i')
            narrow > 0f && narrow == advance(family, 'W')
        }.sorted().filter { it != Font.MONOSPACED }
        return listOf(Font.MONOSPACED) + monospaced
    }

    private fun installed(): List<String> =
        GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toList()

    /**
     * Integer metrics, not fractional: the comparison is "the same column width", and rounding
     * to whole pixels is exactly how the editor will lay the glyphs out.
     */
    private fun advance(family: String, letter: Char): Float {
        val font = Font(family, Font.PLAIN, MEASURE_POINTS)
        val vector = font.createGlyphVector(FontRenderContext(null, true, false), letter.toString())
        return vector.getGlyphMetrics(0).advanceX
    }

    private const val MEASURE_POINTS = 12
}
