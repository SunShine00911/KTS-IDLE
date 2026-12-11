package ktsidle.app.editor

import java.awt.Color
import javax.swing.text.AttributeSet
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument
import ktsidle.app.ui.Palette

/**
 * Paints [KotlinSyntax] tokens onto a document. Colour only — no layout, no
 * completion (ADR-0007, ADR-0015).
 */
class KotlinHighlighter {

    private val plain = attributes(DEFAULT_TEXT)
    private val styles = mapOf(
        TokenKind.KEYWORD to attributes(Color(0x0033B3)),
        TokenKind.STRING to attributes(Color(0x067D17)),
        TokenKind.CHAR to attributes(Color(0x067D17)),
        TokenKind.NUMBER to attributes(Color(0x1750EB)),
        TokenKind.COMMENT to attributes(Color(0x8C8C8C)),
        TokenKind.ANNOTATION to attributes(Color(0x9E880D))
    )

    fun applyTo(document: StyledDocument) {
        val text = document.getText(0, document.length)
        document.setCharacterAttributes(0, document.length, plain, true)
        for (token in KotlinSyntax.tokenize(text)) {
            val style = styles[token.kind] ?: continue
            document.setCharacterAttributes(token.start, token.end - token.start, style, false)
        }
    }

    private fun attributes(color: Color) = SimpleAttributeSet().apply {
        StyleConstants.setForeground(this, color)
    }

    private companion object {
        val DEFAULT_TEXT: Color = Palette.INK
    }
}
