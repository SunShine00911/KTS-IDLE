package ktsidle.app

import ktsidle.app.editor.Search
import ktsidle.app.editor.ScriptEditor
import java.awt.KeyboardFocusManager
import javax.swing.SwingUtilities

/**
 * The find bar's state and the actions that walk it (ticket 05, ADR-0047).
 *
 * Apart from [KtsIdlePanel] because the seven fields below are a machine of their own: they
 * are read and written only while searching, and every one of them is meaningless the moment
 * the bar closes. Leaving them on the panel meant the window held "which match of which query
 * in which text" as permanent state, and that the panel was the only thing that could answer
 * `F3`.
 *
 * The panel keeps what is genuinely its own: the actions (the menu is the shortcut registry,
 * ADR-0031), Find in Files, and where the keyboard is. Everything about *this search* is here.
 *
 * [surface] is asked for on every call rather than held: a held one would still point at the
 * editor of whichever tab was in front when the bar was built.
 */
internal class FindController(
    val bar: FindBar,
    private val console: ConsoleView,
    private val currentEditor: () -> ScriptEditor,
    /** Seam: headless tests cannot take keyboard focus, so they say where the keyboard is. */
    private val holdsConsole: () -> Boolean,
    /** One sentence for the status bar. */
    private val report: (String) -> Unit,
    /** A dialog, for the two cases the status bar would be too quiet for. */
    private val notice: (String) -> Unit
) {

    /** Matches of the current query in the current tab, and which one the caret sits on. */
    private var matches: List<IntRange> = emptyList()
    private var index = -1

    /** The pattern behind the current matches, so a replacement can expand `\1` against it. */
    private var compiled: Search.Compiled? = null

    /** Why the current query produced nothing, when it is the pattern's fault rather than the file's. */
    private var error: String? = null
    private var query = ""

    /**
     * Where the bar looks: whichever text the keyboard was in when it was asked for
     * (ticket v5-04).
     *
     * Decided once, before the bar takes the keyboard, and then remembered while the bar stays
     * open — typing into the query field moves focus out of the text, and re-deciding on every
     * keystroke would flip the search back to the editor behind the console. `F3` and the
     * buttons re-decide from focus, but only when the keyboard is not in the bar.
     */
    private var inConsole = false

    /** The text the current ranges were found in, so a stale range is never stepped onto. */
    private var foundIn = ""

    init {
        bar.onQueryChanged = { refresh() }
        bar.onNext = { next(forward = true) }
        bar.onPrevious = { next(forward = false) }
        bar.onSelectAll = { selectAll() }
        bar.onReplace = { replaceOne() }
        bar.onReplaceAll = { replaceAll() }
        bar.onClose = { close() }
    }

    /** The search options the bar currently shows; Find in Files seeds its own window with them. */
    fun options(): Search.Options = bar.options()

    fun show(replacing: Boolean) {
        // Reopening the bar while the caret is already in it (Ctrl+F, again) must not flip the
        // search back to the editor behind a console the user was reading.
        if (!keyboardInBar()) inConsole = holdsConsole()
        bar.isVisible = true
        val mayReplace = replacing && surface().canReplace
        bar.showReplacing(mayReplace)
        // A dialog here would be louder than the news: the bar simply does not grow a row.
        if (replacing && !mayReplace) report(CONSOLE_READ_ONLY_REPLACE)
        bar.focusQuery()
        refresh()
    }

    fun close() {
        bar.isVisible = false
        matches = emptyList()
        index = -1
        surface().highlight(emptyList())
        surface().focus()
    }

    /**
     * Uses the selection as the query and jumps to the next match (ticket 39).
     *
     * A multi-line selection is refused rather than squeezed into the single-line field: the
     * newline would either be dropped or quoted, and either way the user would be searching
     * for something they did not select.
     */
    fun selectFromSelection() {
        refreshSource()
        val selected = surface().selection()
        if (selected.isBlank()) {
            notice("先选中要查找的文本")
            return
        }
        if ('\n' in selected) {
            notice("选中的内容跨多行，查找框只接受单行")
            return
        }
        bar.setQuery(selected)
        bar.isVisible = true
        bar.showReplacing(bar.isReplacing() && surface().canReplace)
        refresh()
        next(forward = true)
    }

    /** A tab switch changes both the text and its matches; only re-run when the bar is open. */
    fun refreshIfShown() {
        if (bar.isVisible) refresh()
    }

    fun next(forward: Boolean) {
        refreshSource()
        if (!bar.isVisible) show(replacing = false)
        ensureMatches()
        if (matches.isEmpty()) return
        val wrap = bar.options().wrap
        val target = if (index !in matches.indices) {
            val caret = surface().caret()
            if (forward) Search.indexAfter(matches, caret, wrap) else Search.indexBefore(matches, caret, wrap)
        } else {
            Search.nextIndex(matches, index, forward, wrap)
        }
        if (target < 0) {
            // Nothing moved, so the counter still says where the caret is. Saying it out loud is
            // the whole point of the switch: silence here reads as "the file has no other match".
            report(if (forward) "已到文件尾，未环绕" else "已到文件开头，未环绕")
            return
        }
        index = target
        surface().select(matches[index])
        updateCounter()
    }

    /** Recomputes matches from the surface in front; the bar shows `current/total`. */
    private fun refresh() {
        val surface = surface()
        query = bar.query()
        val result = if (query.isEmpty()) {
            Search.Result()
        } else {
            surface.find(query, bar.options())
        }
        matches = result.ranges
        compiled = result.compiled
        error = result.error
        index = -1
        surface.highlight(matches)
        // Leaving tints behind on the text the user is no longer searching would read as
        // "these are still hits".
        if (inConsole) currentEditor().showMatches(emptyList()) else console.find.show(emptyList())
        updateCounter()
    }

    /** Ranges go stale as soon as the text changes, so F3 re-runs the search when needed. */
    private fun ensureMatches() {
        if (matches.isEmpty() || query != bar.query() || surface().text() != foundIn) {
            refresh()
            foundIn = surface().text()
        }
    }

    private fun updateCounter() {
        val failure = error
        bar.setCounter(
            when {
                failure != null -> failure
                bar.query().isEmpty() -> ""
                matches.isEmpty() -> "0/0"
                else -> "${(index + 1).coerceAtLeast(0)}/${matches.size}"
            }
        )
    }

    private fun selectAll() {
        refreshSource()
        ensureMatches()
        surface().highlight(matches)
        report(if (matches.isEmpty()) "没有匹配" else "共 ${matches.size} 处匹配")
        updateCounter()
    }

    private fun replaceOne() {
        if (!surface().canReplace) {
            report(CONSOLE_READ_ONLY_REPLACE)
            return
        }
        ensureMatches()
        if (index !in matches.indices) {
            next(forward = true)
            return
        }
        val range = matches[index]
        val replacement = Search.expandAt(currentEditor().text(), compiled, range, bar.replacement())
        currentEditor().replace(range, replacement)
        refresh()
        next(forward = true)
    }

    private fun replaceAll() {
        if (!surface().canReplace) {
            report(CONSOLE_READ_ONLY_REPLACE)
            return
        }
        ensureMatches()
        if (matches.isEmpty()) {
            val failure = error
            report(failure ?: "没有匹配")
            return
        }
        val text = currentEditor().text()
        val template = bar.replacement()
        val edits = matches.map { it to Search.expandAt(text, compiled, it, template) }
        val count = currentEditor().replaceAll(edits)
        report("已替换 $count 处")
        refresh()
    }

    private fun surface(): FindSurface =
        if (inConsole) ConsoleFindSurface(console) else EditorFindSurface(currentEditor())

    /** `F3` and the bar's buttons follow the keyboard, unless the keyboard is in the bar. */
    private fun refreshSource() {
        if (keyboardInBar()) return
        inConsole = holdsConsole()
    }

    private fun keyboardInBar(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return false
        return SwingUtilities.isDescendingFrom(owner, bar)
    }

    private companion object {
        /** Says why the replace row stayed shut; the console is read-only (ADR-0019). */
        const val CONSOLE_READ_ONLY_REPLACE = "控制台只读，没有替换"
    }
}
