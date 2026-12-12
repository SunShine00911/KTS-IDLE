package ktsidle.app.editor

import java.awt.Color
import javax.swing.text.DefaultStyledDocument
import javax.swing.text.StyleConstants
import ktsidle.app.ui.Palette
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Painting, the layer under `tokenize` (ticket v9-03). `DefaultStyledDocument` is a plain
 * in-memory document, so this suite runs headless — it is the first test `KotlinHighlighter`
 * has had, and it exists because the colour table is now big enough to get wrong silently.
 *
 * Colour values are literals on purpose: `#0000FF` is IDLE's `definition-foreground`
 * (`config-highlight.def:15`), so asserting it against the constant it was copied from
 * would let a change to that constant look correct.
 */
class KotlinHighlighterTest {

    private fun painted(text: String): DefaultStyledDocument {
        val document = DefaultStyledDocument()
        document.insertString(0, text, null)
        KotlinHighlighter().applyTo(document)
        return document
    }

    private fun foreground(document: DefaultStyledDocument, at: Int): Color? =
        StyleConstants.getForeground(document.getCharacterElement(at).attributes)

    private fun bold(document: DefaultStyledDocument, at: Int): Boolean =
        StyleConstants.isBold(document.getCharacterElement(at).attributes)

    @Test
    fun `a declaration name takes IDLE's definition colour`() {
        val document = painted("fun greet()")

        assertEquals(Color(0x0000FF), foreground(document, 4), "the name that follows `fun`")
        assertEquals(Color(0x0033B3), foreground(document, 0), "and `fun` itself stays a keyword")
    }

    @Test
    fun `a type reference has its own colour`() {
        val text = "val x: String"
        val document = painted(text)

        assertEquals(Color(0x267F99), foreground(document, 7), "the `S` of String")
        assertEquals(Palette.INK, foreground(document, 4), "the property name is not painted")
    }

    @Test
    fun `a declared type parameter is a quieter purple`() {
        val document = painted("fun <T> id()")

        assertEquals(Color(0x7A3E9D), foreground(document, 5), "the `T` between the brackets")
    }

    @Test
    fun `a string template keeps the string green and adds weight`() {
        val text = "val s = \"a\${x}\""
        val document = painted(text)

        assertEquals(Color(0x067D17), foreground(document, text.indexOf('$')), "same green as the string")
        assertTrue(bold(document, text.indexOf('$')), "bold is what sets the template apart")
        assertTrue(!bold(document, text.indexOf('a')), "the plain part of the string is not bold")
    }

    @Test
    fun `text no token covers is the default ink`() {
        val document = painted("val x = 1")

        assertEquals(Palette.INK, foreground(document, 4), "`x` is a property name: not painted")
    }

    @Test
    fun `one line mixes the new colours with the old ones`() {
        val text = "fun greet(name: String) = \"hi \${name}\""
        val document = painted(text)

        assertEquals(Color(0x0033B3), foreground(document, 0), "fun")
        assertEquals(Color(0x0000FF), foreground(document, 4), "greet")
        assertEquals(Color(0x267F99), foreground(document, 16), "String")
        assertEquals(Color(0x067D17), foreground(document, text.indexOf('$')), "the template")
        assertTrue(bold(document, text.indexOf('$')))
    }

    @Test
    fun `the six older colours are still what they were`() {
        assertEquals(Color(0x0033B3), foreground(painted("val x = 1"), 0), "keyword")
        assertEquals(Color(0x067D17), foreground(painted("\"s\""), 0), "string")
        assertEquals(Color(0x067D17), foreground(painted("'c'"), 0), "char")
        assertEquals(Color(0x1750EB), foreground(painted("val x = 42"), 8), "number")
        assertEquals(Color(0x8C8C8C), foreground(painted("// note"), 0), "comment")
        assertEquals(Color(0x9E880D), foreground(painted("@Deprecated"), 0), "annotation")
    }

    @Test
    fun `painting twice does not stack attributes`() {
        val text = "fun greet(name: String) = \"hi \${name}\""
        val document = painted(text)
        val before = (0 until text.length).map { foreground(document, it) to bold(document, it) }

        KotlinHighlighter().applyTo(document)

        val after = (0 until text.length).map { foreground(document, it) to bold(document, it) }
        assertEquals(before, after, "each pass replaces the style set instead of adding to it")
    }

    @Test
    fun `repainting after an edit drops weight the text no longer earns`() {
        val document = painted("val s = \"a\${x}\"")
        assertTrue(bold(document, 12), "the template was bold before the edit")

        // `$` becomes `p`: no template is left, so its braces must lose the weight. This is
        // what the whole-document plain pass buys — without it the old token's style stays
        // on characters that are now ordinary string text.
        document.replace(10, 1, "p", null)
        KotlinHighlighter().applyTo(document)

        assertTrue(!bold(document, 12), "the braces are no longer a template")
    }
}
