package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.awt.Color
import java.awt.Component
import javax.swing.JDialog
import javax.swing.JEditorPane
import javax.swing.JScrollPane
import javax.swing.SwingUtilities
import javax.swing.WindowConstants

/**
 * The offline help window (ticket 41).
 *
 * Non-modal on purpose: someone reading "press F5" should be able to press it without
 * closing the instructions first. The document is plain Swing HTML ([HelpText]), so there
 * is no browser, no network, and nothing to install.
 */
internal class HelpWindow(private val owner: Component, private val labels: AppText = UiText.current) {

    private var dialog: JDialog? = null
    private var pane: JEditorPane? = null

    /**
     * Shows [html] in this one window, or refreshes the text and brings it forward when it
     * is already open. One window per panel: opening Help twice must not stack dialogs.
     */
    fun show(html: String) {
        val open = dialog
        if (open != null && open.isDisplayable) {
            pane?.let {
                it.text = html
                it.caretPosition = 0
            }
            open.toFront()
            open.requestFocus()
            return
        }
        val text = JEditorPane("text/html", html).apply {
            isEditable = false
            background = Color.WHITE
            // Without this the pane renders at its own 12 px default instead of the system font,
            // which on Windows reads as a document from another decade.
            putClientProperty(JEditorPane.HONOR_DISPLAY_PROPERTIES, true)
            // ADR-0056: the pane's text is readable; the name is what a screen reader announces.
            accessibleContext.accessibleName = labels["help.name"]
            caretPosition = 0
        }
        val created = JDialog(SwingUtilities.getWindowAncestor(owner), labels["help.title"]).apply {
            defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
            contentPane.add(JScrollPane(text))
            setSize(640, 560)
            setLocationRelativeTo(owner)
        }
        dialog = created
        pane = text
        created.isVisible = true
    }
}
