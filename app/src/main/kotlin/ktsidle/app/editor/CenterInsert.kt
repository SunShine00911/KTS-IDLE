package ktsidle.app.editor

/**
 * Where the view scrolls for IDLE's `center-insert` (ticket v11-01, `editor.py:1051-1057`).
 *
 * Pure arithmetic on line numbers, like [CaretMotion]: the editor reads the visible span and
 * scrolls the result into place, this only says which line should become the top one. That is
 * what makes it testable without a display — a laid-out viewport is needed to *observe* the
 * scroll, not to decide it.
 */
object CenterInsert {

    /**
     * The line that should sit at the top of the view, so that [caretLine] lands in the middle
     * of the rows currently between [firstVisible] and [lastVisible].
     *
     * `lastVisible - firstVisible` rather than a row count: IDLE's `getwindowlines` returns
     * first and last line, and `center()` uses `bot - top`, so a 20-row view has span 19 and
     * the caret ends up nine rows down. `height // 2` truncates — an odd span puts the line
     * one row below the exact middle, which is also what Tk's `yview` gets.
     *
     * Never above line 1 (IDLE's `max(1, ...)`). A span that cannot hold a line — a viewport
     * too short to report two different lines — yields the caret's own line, so the key is a
     * no-op instead of a jump.
     */
    fun topLine(caretLine: Int, firstVisible: Int, lastVisible: Int): Int {
        val span = (lastVisible - firstVisible).coerceAtLeast(0)
        return (caretLine - span / 2).coerceAtLeast(1)
    }
}
