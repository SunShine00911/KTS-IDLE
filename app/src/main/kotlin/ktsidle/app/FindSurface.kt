package ktsidle.app

import ktsidle.app.editor.ScriptEditor
import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import ktsidle.app.editor.Search

/**
 * What the find bar is looking through right now (ticket v5-04).
 *
 * IDLE gets this for free: its Shell inherits `EditorWindow`, so `<<find>>` is bound to the one
 * text the window owns. We have two texts in one window — the selected tab and the console —
 * so the bar asks a surface instead of naming a widget, and the panel decides which surface
 * the keyboard is pointing at.
 *
 * Read-only surfaces exist: [canReplace] is what stops `Ctrl+H` from pretending the console can
 * be edited (ADR-0019 keeps typing in the input line at the bottom).
 */
internal interface FindSurface {

    fun text(): String

    fun caret(): Int

    /** What `Ctrl+F3` searches for: the selection this surface owns. */
    fun selection(): String

    /**
     * The selection as a match range (inclusive end), or null when the caret is collapsed
     * (ADR-0073). This is what tells the controller whether its remembered match is still
     * the one on screen, or just a stale index from before the user clicked elsewhere.
     */
    fun selectionRange(): IntRange?

    fun find(query: String, options: Search.Options): Search.Result

    /** Selects one match and brings it into view. */
    fun select(range: IntRange)

    /** Paints every match; the console has no multi-select, so this is how "all" is shown. */
    fun highlight(ranges: List<IntRange>)

    /** Puts the keyboard back where the text is, after the bar closes. */
    fun focus()

    val canReplace: Boolean
}

internal class EditorFindSurface(
    private val editor: ScriptEditor,
    private val labels: AppText = UiText.current
) : FindSurface {

    override fun text(): String = editor.text()

    override fun caret(): Int = editor.caretOffset()

    override fun selection(): String = editor.selectedText()

    override fun selectionRange(): IntRange? = editor.selectionRange()

    override fun find(query: String, options: Search.Options): Search.Result =
        editor.findResult(query, options, labels)

    override fun select(range: IntRange) = editor.select(range)

    override fun highlight(ranges: List<IntRange>) = editor.showMatches(ranges)

    override fun focus() {
        editor.focus()
    }

    override val canReplace: Boolean = true
}

internal class ConsoleFindSurface(
    private val console: ConsoleView,
    private val labels: AppText = UiText.current
) : FindSurface {

    /**
     * The console's document, not [ConsoleView.fullText]: folded middles are not in the
     * document at all (`FoldedRegions` removes them), so a search sees what IDLE's Auto-Squeeze
     * would leave visible — the user has to open the fold to search inside it.
     */
    override fun text(): String = console.text()

    override fun caret(): Int = console.find.caret()

    override fun selection(): String = console.find.selection()

    override fun selectionRange(): IntRange? = console.find.selectionRange()

    override fun find(query: String, options: Search.Options): Search.Result =
        Search.find(console.text(), query, options, labels)

    override fun select(range: IntRange) = console.find.select(range)

    override fun highlight(ranges: List<IntRange>) = console.find.show(ranges)

    override fun focus() {
        console.find.focus()
    }

    override val canReplace: Boolean = false
}
