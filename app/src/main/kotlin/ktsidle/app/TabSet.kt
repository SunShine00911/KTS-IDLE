package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.awt.Component
import javax.swing.JTabbedPane

/**
 * The window's documents, and the four things that have to stay in step with each of them.
 *
 * A tab used to be five parallel containers on the panel — the document list, the strip
 * component map, two typing-aid maps, and the `JTabbedPane` itself — with `addTab` writing
 * four of them and `closeTab` deleting four. Forgetting one was a silent defect: a header
 * that stops following its title, a completion popup still holding a closed tab's component.
 * The pairing lives here so it cannot be half-done.
 *
 * This holds no policy. Closing a tab asks about unsaved edits, forgets the session and
 * discards the scratch file — all of that is the panel's, because it needs the dialogs and
 * the session. Here is only "which documents exist, which one is in front, and what belongs
 * to each".
 */
internal class TabSet(val pane: JTabbedPane, private val labels: AppText = UiText.current) {

    /** Everything that belongs to one document but is not the document itself. */
    private class Extras(
        val header: TabHeader,
        var completion: CompletionController? = null,
        var callTip: CallTipController? = null
    )

    private val order = mutableListOf<EditorTab>()
    private val extras = mutableMapOf<EditorTab, Extras>()

    val size: Int get() = order.size

    /** The documents, in strip order. Read-only: adding and removing go through [add]/[forget]. */
    fun all(): List<EditorTab> = order

    fun titles(): List<String> = order.map { it.tabTitle() }

    /** The tab in front; the first one when the pane somehow has nothing selected. */
    fun current(): EditorTab = of(pane.selectedComponent) ?: order.first()

    fun of(component: Component?): EditorTab? = order.firstOrNull { it.editor === component }

    fun indexOf(tab: EditorTab): Int = pane.indexOfComponent(tab.editor)

    fun headerOf(tab: EditorTab): TabHeader? = extras[tab]?.header

    fun completionOf(tab: EditorTab): CompletionController? = extras[tab]?.completion

    fun callTipOf(tab: EditorTab): CallTipController? = extras[tab]?.callTip

    /** Test seam: the strip component at [index], or null when the index is out of range. */
    fun header(index: Int): TabHeader? =
        if (index in 0 until pane.tabCount) pane.getTabComponentAt(index) as? TabHeader else null

    /**
     * Puts [tab] on the strip with its own header, which is where the × and the title live
     * (ADR-0031): the pane keeps a title only for accessibility and for the tests that read it.
     */
    fun add(tab: EditorTab, onClose: () -> Unit, onSelect: () -> Unit) {
        order += tab
        pane.addTab(tab.tabTitle(), tab.editor)
        val index = pane.indexOfComponent(tab.editor)
        val header = TabHeader(tab.tabTitle(), labels)
        header.toolTipText = tab.tooltip()
        header.onClose = onClose
        header.onSelect = onSelect
        pane.setTabComponentAt(index, header)
        pane.setToolTipTextAt(index, tab.tooltip())
        extras[tab] = Extras(header)
    }

    /** Hangs the two typing aids (tickets v6-02/03) on a tab that is already on the strip. */
    fun attachAids(tab: EditorTab, completion: CompletionController, callTip: CallTipController) {
        extras[tab]?.apply {
            this.completion = completion
            this.callTip = callTip
        }
    }

    /** Takes [tab] off the strip and out of every map, closing the aids it still owns. */
    fun forget(tab: EditorTab) {
        val index = indexOf(tab)
        if (index >= 0) pane.remove(index)
        extras.remove(tab)?.let { held ->
            held.completion?.close()
            held.callTip?.close()
        }
        tab.editor.dispose()
        order.remove(tab)
    }

    fun select(tab: EditorTab) {
        val index = indexOf(tab)
        if (index >= 0) pane.selectedIndex = index
    }

    /** Selects by position and hands the caret to the editor; an out-of-range index is ignored. */
    fun selectIndex(index: Int) {
        if (index !in order.indices) return
        pane.selectedComponent = order[index].editor
        order[index].editor.focus()
    }

    /** `Ctrl+Tab` and `Ctrl+1`..`Ctrl+9`: a step of [step] wrapped around the strip. */
    fun cycle(step: Int) {
        if (order.size < 2) return
        selectIndex(Math.floorMod(pane.selectedIndex + step, order.size))
    }

    /**
     * One place where a title lands: the pane's own title (accessibility, tests) and the
     * visible header next to the ×, which is what the user reads.
     */
    fun syncTitle(tab: EditorTab) {
        val index = indexOf(tab)
        if (index < 0) return
        pane.setTitleAt(index, tab.tabTitle())
        pane.setToolTipTextAt(index, tab.tooltip())
        extras[tab]?.header?.apply {
            setTitle(tab.tabTitle())
            toolTipText = tab.tooltip()
        }
    }

    fun syncTitles() {
        order.forEach(::syncTitle)
    }

    /** Every completion list the tabs hold, for the sibling-aid and run/stop paths. */
    fun closeCompletions() {
        extras.values.forEach { held -> held.completion?.close() }
    }

    /** Every call tip the tabs hold, for the sibling-aid and run/stop paths. */
    fun closeCallTips() {
        extras.values.forEach { held -> held.callTip?.close() }
    }
}
