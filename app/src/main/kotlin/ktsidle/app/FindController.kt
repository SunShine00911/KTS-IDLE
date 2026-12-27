package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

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
    private val notice: (String) -> Unit,
    private val labels: AppText = UiText.current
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
        if (replacing && !mayReplace) report(labels["find.consoleReadOnly"])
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
            notice(labels["find.selectTextFirst"])
            return
        }
        if ('\n' in selected) {
            notice(labels["find.selectionMultiline"])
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
        val current = currentIndex()
        val target = if (current < 0) {
            val caret = surface().caret()
            if (forward) Search.indexAfter(matches, caret, wrap) else Search.indexBefore(matches, caret, wrap)
        } else {
            Search.nextIndex(matches, current, forward, wrap)
        }
        if (target < 0) {
            // Nothing moved, so the counter still says where the caret is. Saying it out loud is
            // the whole point of the switch: silence here reads as "the file has no other match".
            report(if (forward) labels["find.atEnd"] else labels["find.atStart"])
            return
        }
        index = target
        surface().select(matches[index])
        updateCounter()
    }

    /** Recomputes matches from the surface in front; the bar shows `current/total`. */
    private fun refresh() {
        val surface = surface()
        val nextQuery = bar.query()
        // Compute first, then publish every field together: a search that fails must not leave
        // the new query paired with the previous query's matches, pattern or error (ADR-0061).
        val result = try {
            if (nextQuery.isEmpty()) Search.Result() else surface.find(nextQuery, bar.options())
        } catch (failure: Throwable) {
            // Search.find already turns bad patterns, timeouts and regex stack overflows into a
            // result; anything reaching here is an unexpected failure, not a user pattern error.
            AppLog.report("find refresh failed", failure)
            Search.Result(error = labels.format("files.searchFailed", failure.message ?: failure::class.java.simpleName))
        }
        query = nextQuery
        matches = result.ranges
        compiled = result.compiled
        error = result.error
        index = -1
        foundIn = surface.text()
        surface.highlight(matches)
        // Leaving tints behind on the text the user is no longer searching would read as
        // "these are still hits".
        if (inConsole) currentEditor().showMatches(emptyList()) else console.find.show(emptyList())
        updateCounter()
    }

    /**
     * The index of the match the user is actually sitting on, or -1 when there is none
     * (ADR-0073). [index] alone is only a memory of the last step: after a click, a caret
     * move or a selection of other text it is stale, and stepping from it would ignore the
     * place the user just pointed at. The match still counts only while it is the selection.
     */
    private fun currentIndex(): Int =
        if (index in matches.indices && surface().selectionRange() == matches[index]) index else -1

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
        report(if (matches.isEmpty()) labels["find.noMatch"] else labels.format("find.matchCount", matches.size))
        updateCounter()
    }

    private fun replaceOne() {
        if (!surface().canReplace) {
            report(labels["find.consoleReadOnly"])
            return
        }
        ensureMatches()
        val current = currentIndex()
        if (current < 0) {
            next(forward = true)
            return
        }
        val range = matches[current]
        val replacement = Search.expandAt(currentEditor().text(), compiled, range, bar.replacement())
        currentEditor().replace(range, replacement)
        refresh()
        next(forward = true)
    }

    private fun replaceAll() {
        if (!surface().canReplace) {
            report(labels["find.consoleReadOnly"])
            return
        }
        ensureMatches()
        if (matches.isEmpty()) {
            val failure = error
            report(failure ?: labels["find.noMatch"])
            return
        }
        val text = currentEditor().text()
        val template = bar.replacement()
        val edits = matches.map { it to Search.expandAt(text, compiled, it, template) }
        val count = currentEditor().replaceAll(edits)
        report(labels.format("find.replacedCount", count))
        refresh()
    }

    private fun surface(): FindSurface =
        if (inConsole) ConsoleFindSurface(console, labels) else EditorFindSurface(currentEditor(), labels)

    /** `F3` and the bar's buttons follow the keyboard, unless the keyboard is in the bar. */
    private fun refreshSource() {
        if (keyboardInBar()) return
        inConsole = holdsConsole()
    }

    private fun keyboardInBar(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner ?: return false
        return SwingUtilities.isDescendingFrom(owner, bar)
    }

}
