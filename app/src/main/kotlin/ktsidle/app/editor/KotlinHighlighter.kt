package ktsidle.app.editor

import java.awt.Color
import javax.swing.text.AttributeSet
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument
import ktsidle.app.ui.Palette

/**
 * Paints [KotlinSyntax] tokens onto a document. Colour and weight only — no layout, no
 * completion (ADR-0007, ADR-0015, ADR-0054).
 */
class KotlinHighlighter {

    private val plain = attributes(DEFAULT_TEXT)
    private val styles = mapOf(
        TokenKind.KEYWORD to attributes(Color(0x0033B3)),
        TokenKind.STRING to attributes(Color(0x067D17)),
        TokenKind.CHAR to attributes(Color(0x067D17)),
        TokenKind.NUMBER to attributes(Color(0x1750EB)),
        TokenKind.COMMENT to attributes(Color(0x8C8C8C)),
        TokenKind.ANNOTATION to attributes(Color(0x9E880D)),
        // ADR-0054 decision B. `#0000FF` is IDLE's `definition-foreground`, not a taste
        // call; the other three are ours, kept clear of keyword blue and string green.
        TokenKind.DECLARATION_NAME to attributes(Color(0x0000FF)),
        TokenKind.TYPE_REF to attributes(Color(0x267F99)),
        TokenKind.TYPE_PARAMETER to attributes(Color(0x7A3E9D)),
        // Same green plus weight: a template usually holds a variable name, and bold says
        // "code inside a string" without adding a seventh colour to the palette.
        TokenKind.STRING_TEMPLATE to attributes(Color(0x067D17), bold = true)
    )

    fun applyTo(document: StyledDocument) {
        val text = document.getText(0, document.length)
        document.setCharacterAttributes(0, document.length, plain, true)
        for (token in KotlinSyntax.tokenize(text)) {
            val style = styles[token.kind] ?: continue
            document.setCharacterAttributes(token.start, token.end - token.start, style, false)
        }
    }

    private fun attributes(color: Color, bold: Boolean = false) = SimpleAttributeSet().apply {
        StyleConstants.setForeground(this, color)
        if (bold) StyleConstants.setBold(this, true)
    }

    private companion object {
        val DEFAULT_TEXT: Color = Palette.INK
    }
}
