package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

/**
 * How one console line is drawn. The vocabulary lives here, next to the model, so the model
 * can be tested without a text pane; [ConsoleView] maps each value to a colour (ADR-0046 §6).
 */
enum class ConsoleLineStyle {
    Output,
    Error,

    /** The one line that stands in for the folded middle. */
    Hint
}

/** One rendered line, newline included — a console model is a sequence of lines, not a blob. */
data class ConsoleLine(val text: String, val style: ConsoleLineStyle)

/**
 * The model of one contiguous run of output, and the rule that decides how much of it is shown
 * (ADR-0046 §6).
 *
 * `for (i in 1..100000) println(i)` produces a hundred thousand lines. The model keeps all of
 * them — folding is a display decision, and a fold that threw the middle away could never be
 * expanded back into the text the script actually wrote. What is *shown* is the first line, a
 * hint, and the newest [FOLD_AFTER] − 1 lines.
 *
 * ## Why the head is one line and not half
 *
 * IDLE's `squeezer` keeps the first and last halves. Reading a long output means reading its
 * **end** — compile logs, the tail of a loop — and the head is worth exactly one line: what
 * did it start with. This is a deliberate departure from IDLE and is recorded as one.
 *
 * The threshold counts lines, not bytes: 8 MB per stream stays as the last resort in the
 * execution core (ADR-0042), and the two never compete — one is typography, the other is the
 * ceiling.
 *
 * And it counts **logical** lines, not the rows a wrapped line would occupy. IDLE counts rows
 * (`squeezer.count_lines_with_wrapping`) because its Shell re-wraps at the widget width
 * (`wrap="char"`); this console does not wrap — a long line is one row with a horizontal
 * scrollbar — so "rows at the current width" would just be a slower spelling of "lines". One
 * consequence, accepted: a single 5000-character line never folds (ADR-0046, 2026-12-11).
 */
class ConsoleBuffer(
    private val foldAfter: Int = FOLD_AFTER,
    private val headLines: Int = HEAD_LINES,
    private val labels: AppText = UiText.current
) {

    init {
        require(headLines >= 1) { labels.format("console.headLinesMin", headLines) }
        require(foldAfter > headLines + 1) { labels.format("console.foldThreshold", foldAfter) }
    }

    private val lines = ArrayList<ConsoleLine>()

    /** Set once the user asks to see everything; folding does not come back on its own. */
    private var expanded = false

    val size: Int get() = lines.size

    val isEmpty: Boolean get() = lines.isEmpty()

    /** True when this region is long enough to fold and the user has not expanded it. */
    val folded: Boolean get() = !expanded && lines.size > foldAfter

    /** Lines the hint stands in for; zero unless [folded]. */
    val hiddenCount: Int get() = if (folded) lines.size - headLines - tailCount else 0

    /** How many lines stay above the hint; the view needs it to find the hint in the document. */
    val headLineCount: Int get() = headLines

    /** How many of the newest lines stay visible under the hint. */
    val tailCount: Int get() = foldAfter - headLines

    fun add(line: ConsoleLine) {
        lines += line
    }

    fun add(text: String, style: ConsoleLineStyle) = add(ConsoleLine(text, style))

    /**
     * What the console shows: the head, the hint, then the newest [tailCount] lines.
     *
     * Always a snapshot: the view diffs the previous answer against the next one, and handing
     * out the live list would make every comparison "unchanged" because both sides are the
     * same object.
     */
    fun visible(): List<ConsoleLine> {
        if (!folded) return ArrayList(lines)
        return buildList {
            addAll(lines.subList(0, headLines))
            add(ConsoleLine(hintText(hiddenCount, labels), ConsoleLineStyle.Hint))
            addAll(lines.subList(lines.size - tailCount, lines.size))
        }
    }

    /** Everything, in the order the script wrote it — what copy and save must hand over. */
    fun fullText(): String = lines.joinToString("") { it.text }

    /** Only what is on screen right now, hint included. */
    fun visibleText(): String = visible().joinToString("") { it.text }

    /** The lines the hint hides. Empty unless [folded]. */
    fun hiddenText(): String =
        if (!folded) "" else lines.subList(headLines, lines.size - tailCount).joinToString("") { it.text }

    /** @return true when this call changed the fold state. */
    fun expand(): Boolean {
        if (!folded) return false
        expanded = true
        return true
    }

    /** @return true when this call changed the fold state. */
    fun collapse(): Boolean {
        if (!expanded) return false
        expanded = false
        return true
    }

    /**
     * Collapses runs of blank lines into one (IDLE `Squeeze`, ticket v4-04).
     *
     * This is an **edit**, not typography: the dropped lines leave the model, so copy and
     * save hand over the squeezed text. Folding is reversible and stays that way; squeezing
     * is a one-way tidy-up the user asked for, which is why the menu can offer it without
     * contradicting ADR-0046 §6.
     *
     * @return true when anything was dropped, so the view knows to redraw.
     */
    fun squeeze(): Boolean {
        if (lines.size < 2) return false
        val kept = ArrayList<ConsoleLine>(lines.size)
        var previousBlank = false
        var changed = false
        for (line in lines) {
            val blank = line.text.isBlank()
            if (blank && previousBlank) {
                changed = true
                continue
            }
            kept += line
            previousBlank = blank
        }
        if (!changed) return false
        lines.clear()
        lines.addAll(kept)
        return true
    }

    internal companion object {
        /** IDLE's `[PyShell] auto-squeeze-min-lines`. */
        const val FOLD_AFTER = 50

        /** One line of head, so a reader can tell what the output started with. */
        const val HEAD_LINES = 1

        fun hintText(hidden: Int, text: AppText = UiText.current): String =
            text.format("console.foldHint", hidden)
    }
}
