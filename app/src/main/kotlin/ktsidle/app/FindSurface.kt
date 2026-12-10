package ktsidle.app

import ktsidle.app.editor.ScriptEditor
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

    fun find(query: String, options: Search.Options): Search.Result

    /** Selects one match and brings it into view. */
    fun select(range: IntRange)

    /** Paints every match; the console has no multi-select, so this is how "all" is shown. */
    fun highlight(ranges: List<IntRange>)

    /** Puts the keyboard back where the text is, after the bar closes. */
    fun focus()

    val canReplace: Boolean
}

internal class EditorFindSurface(private val editor: ScriptEditor) : FindSurface {

    override fun text(): String = editor.text()

    override fun caret(): Int = editor.caretOffset()

    override fun selection(): String = editor.selectedText()

    override fun find(query: String, options: Search.Options): Search.Result =
        editor.findResult(query, options)

    override fun select(range: IntRange) = editor.select(range)

    override fun highlight(ranges: List<IntRange>) = editor.showMatches(ranges)

    override fun focus() {
        editor.focus()
    }

    override val canReplace: Boolean = true
}

internal class ConsoleFindSurface(private val console: ConsoleView) : FindSurface {

    /**
     * The console's document, not [ConsoleView.fullText]: folded middles are not in the
     * document at all (`FoldedRegions` removes them), so a search sees what IDLE's Auto-Squeeze
     * would leave visible — the user has to open the fold to search inside it.
     */
    override fun text(): String = console.text()

    override fun caret(): Int = console.caretOffset()

    override fun selection(): String = console.selectedText()

    override fun find(query: String, options: Search.Options): Search.Result =
        Search.find(console.text(), query, options)

    override fun select(range: IntRange) = console.selectMatch(range)

    override fun highlight(ranges: List<IntRange>) = console.showMatches(ranges)

    override fun focus() {
        console.focusText()
    }

    override val canReplace: Boolean = false
}
