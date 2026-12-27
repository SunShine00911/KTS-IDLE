package ktsidle.app

import java.awt.Component
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.text.DefaultHighlighter
import ktsidle.app.ui.Palette

/**
 * 查找在控制台上要的那几件事：命中标记、单条选中、光标与焦点归属（ADR-0047）。
 *
 * 从 [ConsoleView] 拆出来有两个理由：那边已经到 36 个函数（detekt 门槛 30），而
 * 「怎么标命中」与「怎么追加输出」本来也不是同一件事。标记只碰 `highlighter`，从不改
 * 文档——控制台正文是这次运行留下的记录，染色会让记录说谎。
 */
internal class ConsoleFind(private val textPane: JTextPane) {

    private class Mark(val tag: Any, val range: IntRange)

    /** Search hits, yellow like the editor's; kept out of the document (ticket v5-04). */
    private val painter = DefaultHighlighter.DefaultHighlightPainter(Palette.MATCH)
    private val marks = mutableListOf<Mark>()

    /** Test seam: the output's text component, so focus ownership can be asserted. */
    internal val pane: JTextPane get() = textPane

    /**
     * Paints every match the way the editor does. Marks live in the highlighter, never in the
     * document: the console text is the record of what the run printed, and tinting it
     * permanently would make the record a lie.
     */
    fun show(ranges: List<IntRange>) {
        clear()
        ranges.take(MAX_MARKS).forEach { range ->
            val tag = textPane.highlighter.addHighlight(range.first, range.last + 1, painter)
            marks += Mark(tag, range)
        }
    }

    /**
     * Selects one match and scrolls it into view — the console's `select`.
     *
     * A `TextPane` has one selection, so "all matches" is a highlight, not a multi-select;
     * this is the single-match counterpart the F3 path needs.
     */
    fun select(range: IntRange) {
        textPane.select(range.first, range.last + 1)
        textPane.modelToView2D(range.first)?.let { textPane.scrollRectToVisible(it.bounds) }
    }

    /** The caret's offset, which is where a first F3 starts from. */
    fun caret(): Int = textPane.caretPosition

    /**
     * Whether the keyboard is in the output itself.
     *
     * The REPL input line is a child of the console panel, so "the console has focus" is not
     * enough: while the user types a command, F3 must not start searching the output that
     * happens to sit above it.
     */
    fun holdsKeyboard(owner: Component?): Boolean =
        owner != null && (owner === textPane || SwingUtilities.isDescendingFrom(owner, textPane))

    /** What `Ctrl+F3` in the console would search for. */
    fun selection(): String = textPane.selectedText ?: ""

    /**
     * The selection as a match range (inclusive end), or null when the caret is collapsed
     * (ADR-0073). The inclusive end matches the ranges [show] paints and `Search` returns,
     * so the controller can compare the two directly.
     */
    fun selectionRange(): IntRange? {
        val start = textPane.selectionStart
        val end = textPane.selectionEnd
        return if (start >= end) null else start..(end - 1)
    }

    /** Moves the keyboard into the output, the way a click does. */
    fun focus() = textPane.requestFocusInWindow()

    /** Test seam: what is painted as a match right now. */
    internal fun marked(): List<IntRange> = marks.map { it.range }

    /** Drops every mark; folding rewrites the document under them, so it calls this too. */
    fun clear() {
        marks.forEach { mark -> runCatching { textPane.highlighter.removeHighlight(mark.tag) } }
        marks.clear()
    }

    private companion object {
        /**
         * How many hits get painted. Each mark is an object the highlighter walks on every
         * repaint, and an 8 MB log can hold hundreds of thousands of them for a one-character
         * query; the counter still reports the true total, but the paint stops here so opening
         * the bar cannot freeze the event thread.
         */
        const val MAX_MARKS = 2_000
    }
}
