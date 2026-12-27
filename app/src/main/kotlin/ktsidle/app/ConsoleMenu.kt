package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import ktsidle.app.ui.action

import java.awt.event.MouseEvent
import javax.swing.JCheckBoxMenuItem
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.JTextPane

/**
 * The console's context menu (ADR-0046 §6, ticket v4-04).
 *
 * Split out of [ConsoleView] because "which verbs does a console offer" is a policy of its
 * own: three copy answers, a jump, a tidy-up, the fold switch and the transcript save. The
 * view keeps the document and the fold state; this keeps the menu, its greying rules and the
 * offset the last right-click landed on.
 *
 * Everything it needs about text goes through the pane and the four lambdas: copy and jump
 * results leave through callbacks, and verb states can be driven headlessly.
 */
internal class ConsoleMenu(
    private val pane: JTextPane,
    private val folded: FoldedRegions,
    private val copyToClipboard: (String) -> Unit,
    private val onJump: (JumpTarget) -> Unit,
    private val onSave: () -> Unit,
    private val strings: AppText = UiText.current
) {

    private val popup = JPopupMenu()

    /** The context-menu switch; its label says what is folded, its state says whether. */
    private val foldItem: JCheckBoxMenuItem = JCheckBoxMenuItem(strings["console.menu.foldLong"]).apply {
        isSelected = folded.folding
        addActionListener(action(strings["console.menu.foldLong"]) { setFolding(!isSelected) })
    }

    /** Copy of the selection only, folded middles spliced back. */
    private val copySelectionItem: JMenuItem = item(strings["console.menu.copySelection"]) { copySelection() }

    /** Jump to the `file:line` the selection or the click points at. */
    private val jumpItem: JMenuItem = item(strings["console.menu.jumpTo"]) { jumpTargetFromMenu()?.let(onJump) }

    /** Where the last right-click landed, for the 「转到」 item. */
    private var popupOffset = -1

    init {
        // Three copy verbs, because a console has three answers to "which text": what you
        // selected, what is on screen, and everything the script wrote. The folded middle
        // must never go missing from the last one.
        popup.add(copySelectionItem)
        popup.add(item(strings["console.menu.copyVisible"]) { copyToClipboard(shownText()) })
        popup.add(item(strings["console.menu.copyAll"]) { copyToClipboard(fullText()) })
        popup.addSeparator()
        popup.add(jumpItem)
        popup.add(item(strings["console.menu.squeeze"]) { squeezeBlankLines() })
        popup.addSeparator()
        popup.add(foldItem)
        popup.add(item(strings["console.menu.saveAs"]) { onSave() })
    }

    /** Shows the menu at a right-click; `offset` is where the click landed in the document. */
    fun show(event: MouseEvent) {
        popupOffset = pane.viewToModel2D(event.point)
        updateState()
        popup.show(pane, event.x, event.y)
    }

    /**
     * Two verbs only mean something with a selection or a location under the cursor; a greyed
     * item says that up front instead of failing silently when clicked.
     */
    private fun updateState() {
        copySelectionItem.isEnabled = pane.selectionStart < pane.selectionEnd
        jumpItem.isEnabled = jumpTargetFromMenu() != null
    }

    private fun copySelection() {
        val text = selectedCopyText()
        if (text.isNotEmpty()) copyToClipboard(text)
    }

    /** What 「复制选中」 puts on the clipboard: the selection, folded middles spliced back. */
    fun selectedCopyText(): String {
        val from = pane.selectionStart
        val to = pane.selectionEnd
        if (from >= to) return ""
        return folded.textIn(shownText(), from, to)
    }

    /** Selects the whole output, for the edit menu while the keyboard is in the console. */
    fun selectAllOutput() = pane.selectAll()

    /**
     * The `file:line` this menu action should follow: the selection first (a user who
     * selected text meant that text), then the line the click landed on.
     */
    private fun jumpTargetFromMenu(): JumpTarget? {
        pane.selectedText?.takeIf { it.isNotBlank() }?.let { selected ->
            LocationText.find(selected)?.let { return it }
        }
        return LocationText.find(lineTextAt(popupOffset))
    }

    /** The whole line containing [offset], without its newline; empty off the document. */
    private fun lineTextAt(offset: Int): String {
        val document = pane.document
        if (offset < 0 || offset > document.length) return ""
        val all = document.getText(0, document.length)
        val start = all.lastIndexOf('\n', offset - 1) + 1
        val end = all.indexOf('\n', offset).let { if (it < 0) all.length else it }
        return all.substring(start, end.coerceAtLeast(start))
    }

    private fun squeezeBlankLines() = folded.squeezeAll()

    /** Menu clicks arrive on the event thread, so the fold change can be applied directly. */
    private fun setFolding(enabled: Boolean) {
        foldItem.isSelected = enabled
        folded.setFolding(enabled)
    }

    private fun shownText(): String = pane.document.getText(0, pane.document.length)

    private fun fullText(): String = folded.fullText(shownText())

    private fun item(label: String, body: () -> Unit) = JMenuItem(action(label, body = body))

    // ---- test seams ----------------------------------------------------------

    fun labels(): List<String> =
        (0 until popup.componentCount).mapNotNull { (popup.getComponent(it) as? JMenuItem)?.text }

    fun enabled(label: String): Boolean = itemNamed(label)?.isEnabled ?: false

    fun click(label: String): Boolean {
        val item = itemNamed(label) ?: return false
        item.doClick()
        return true
    }

    /** Greys the menu exactly as a right-click at [offset] would. */
    fun refreshAt(offset: Int) {
        popupOffset = offset
        updateState()
    }

    fun setFoldingForTest(enabled: Boolean) = setFolding(enabled)

    fun foldSwitchLabel(): String = foldItem.text

    private fun itemNamed(label: String): JMenuItem? = (0 until popup.componentCount)
        .mapNotNull { popup.getComponent(it) as? JMenuItem }
        .firstOrNull { it.text == label }

}
