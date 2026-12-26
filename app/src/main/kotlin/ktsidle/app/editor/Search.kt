package ktsidle.app.editor

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Search for the find bar (ticket 05) and the file walker (ticket 01).
 *
 * The field is a search box by default: a `(` typed with `正则` unchecked stays a character.
 * With it checked it is a query language, and half of every pattern in progress is invalid —
 * so a broken pattern comes back as [Result.error], never as an exception thrown into the
 * event thread that is still typing.
 */
object Search {

    data class Options(
        val caseSensitive: Boolean = false,
        val wholeWord: Boolean = false,
        /** `Wrap around` in IDLE's dialog: on by default, off means "stop at the end". */
        val wrap: Boolean = true,
        /** `Regular expression` in IDLE's dialog: off by default, same as IDLE's `revar`. */
        val regex: Boolean = false
    )

    /** A compiled pattern, kept so a replacement can expand `\1` against the same rules. */
    class Compiled internal constructor(val regex: Regex)

    /**
     * What a search produced. [error] is the only thing a caller must look at before using
     * [ranges]: an invalid pattern has no ranges and says why.
     */
    data class Result(
        val ranges: List<IntRange> = emptyList(),
        val error: String? = null,
        val compiled: Compiled? = null
    )

    /** Half-open ranges (`first until last`), left to right, never overlapping. */
    fun findAll(
        text: String,
        query: String,
        options: Options = Options(),
        labels: AppText = UiText.current
    ): List<IntRange> = find(text, query, options, labels).ranges

    fun find(
        text: String,
        query: String,
        options: Options = Options(),
        labels: AppText = UiText.current,
        budgetMs: Long = DEFAULT_BUDGET_MS
    ): Result = when {
        query.isEmpty() -> Result()
        !options.regex -> Result(literalMatches(text, query, options))
        else -> regexFind(text, query, options, labels, budgetMs)
    }

    private fun regexFind(
        text: String,
        query: String,
        options: Options,
        labels: AppText,
        budgetMs: Long
    ): Result {
        val compiled = try {
            compile(query, options)
        } catch (broken: PatternSyntaxException) {
            return Result(error = errorText(broken, labels))
        } catch (_: StackOverflowError) {
            return Result(error = labels["search.tooComplex"])
        }
        return try {
            val ranges = regexRanges(compiled.regex, DeadlineText(text, System.nanoTime() + budgetMs * 1_000_000))
            Result(ranges, compiled = compiled)
        } catch (_: SearchTimeout) {
            Result(error = labels["search.timeout"])
        } catch (_: StackOverflowError) {
            // Deeply nested or catastrophic backtracking can exhaust the stack before the
            // deadline is ever sampled; that is a search failure to report, not an Error
            // escaping into the event thread (ADR-0061).
            Result(error = labels["search.tooComplex"])
        }
    }

    /** Walks the matcher over [input], collecting non-empty half-open ranges. */
    private fun regexRanges(regex: Regex, input: CharSequence): List<IntRange> {
        val matcher = regex.toPattern().matcher(input)
        val found = ArrayList<IntRange>()
        while (matcher.find()) {
            val start = matcher.start()
            val end = matcher.end()
            // `a*` matches the gap between characters; a gap has nothing to show.
            if (start != end) found += start until end
        }
        return found
    }

    const val DEFAULT_BUDGET_MS = 750L

    /**
     * Compiles [query] as a pattern, wrapping it for `整词` the way IDLE's `getcookedpat` does.
     *
     * The raw pattern is compiled first on purpose: a syntax error then points at the character
     * the user just typed, instead of five characters into `\b(?:`.
     */
    fun compile(query: String, options: Options): Compiled {
        val raw = Regex(query, flags(options))
        if (!options.wholeWord) return Compiled(raw)
        return Compiled(Regex(wholeWord("(?:$query)"), flags(options)))
    }

    /**
     * The one 整词 rule shared by the find bar, regex mode and Find in Files: a match must not
     * touch another character of the identifier alphabet on either side. Java's `\b` is not
     * usable here because it only knows ASCII word characters, and Kotlin names may contain
     * `$` as well as non-ASCII letters and digits.
     */
    internal fun wholeWord(pattern: String): String = "(?<!$WORD_CHAR)(?:$pattern)(?!$WORD_CHAR)"

    /** One sentence a person can act on, with the offset where the pattern stopped making sense. */
    fun errorText(broken: PatternSyntaxException, labels: AppText = UiText.current): String {
        val description = broken.description.orEmpty()
        val index = broken.index
        return if (index >= 0) {
            labels.format("search.patternErrorAt", index, description)
        } else {
            labels.format("search.patternError", description)
        }
    }

    /**
     * The text to insert at [range]: [template] verbatim outside regex mode, group-expanded in it.
     *
     * `\0` is the whole match and `\1`..`\9` are the groups — Python's spelling, because IDLE
     * is the model and `$1` is the one people get wrong after switching.
     */
    fun expandAt(text: String, compiled: Compiled?, range: IntRange, template: String): String {
        if (compiled == null) return template
        val match = compiled.regex.find(text, range.first) ?: return template
        if (match.range != range) return template
        return expand(template, match)
    }

    fun expand(template: String, match: MatchResult): String {
        val out = StringBuilder(template.length)
        var i = 0
        while (i < template.length) {
            val char = template[i]
            val next = template.getOrNull(i + 1)
            // Each branch says how far the cursor moves, so the escapes are decided once here
            // instead of by two `continue`s that detekt (rightly) reads as a hard loop to follow.
            val group = if (char == '\\' && next != null && next.isDigit()) next - '0' else -1
            when {
                group >= 0 -> {
                    out.append(if (group < match.groupValues.size) match.groupValues[group] else "")
                    i += 2
                }

                char == '\\' && next == '\\' -> {
                    out.append('\\')
                    i += 2
                }

                else -> {
                    out.append(char)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun flags(options: Options): Set<RegexOption> =
        if (options.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)

    private fun literalMatches(text: String, query: String, options: Options): List<IntRange> {
        // Matched in place rather than over lowercased copies: case folding can change the
        // length of a string (`İ` lowercases to `i` + combining dot), and offsets taken from
        // the folded copy then point one character off in the original.
        val flags = if (options.caseSensitive) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        val quoted = Pattern.quote(query)
        val body = if (options.wholeWord) wholeWord(quoted) else quoted
        val matcher = Pattern.compile(body, flags).matcher(text)
        val found = mutableListOf<IntRange>()
        while (matcher.find()) {
            found += matcher.start() until matcher.end()
        }
        return found
    }

    /**
     * The match after [index] in document order, wrapping at the end. -1 means "no match is
     * current yet", which is how the first F3 lands on the first match — and, with [wrap] off,
     * also "there is no next one": the end of the list is a place to stop, not to turn around.
     */
    fun nextIndex(matches: List<IntRange>, index: Int, forward: Boolean = true, wrap: Boolean = true): Int {
        if (matches.isEmpty()) return -1
        // The first F3 has no current match, so it lands on the nearest end of the list rather
        // than wrapping: "nothing is current" is not "I ran out".
        if (index !in matches.indices) return if (forward) 0 else matches.lastIndex
        val step = if (forward) index + 1 else index - 1
        return if (step in matches.indices) step else if (wrap) (if (forward) 0 else matches.lastIndex) else -1
    }

    /**
     * Index of the first match at or after [offset]; the caret decides where the search
     * resumes. With [wrap] off, a caret past the last match has nothing left to find.
     */
    fun indexAfter(matches: List<IntRange>, offset: Int, wrap: Boolean = true): Int {
        val found = matches.indexOfFirst { it.first >= offset }
        return when {
            found >= 0 -> found
            wrap -> 0
            else -> -1
        }
    }

    /**
     * Index of the last match that starts strictly before [offset]: the caret decides where a
     * backward search resumes, and a caret sitting on a match's first character steps past it
     * instead of re-selecting what the reader is already looking at.
     *
     * With [wrap] off, running out of matches above means "stop"; with it on, continue from
     * the bottom, which is what F3 has always done.
     */
    fun indexBefore(matches: List<IntRange>, offset: Int, wrap: Boolean = true): Int {
        val found = matches.indexOfLast { it.first < offset }
        return when {
            found >= 0 -> found
            wrap && matches.isNotEmpty() -> matches.lastIndex
            else -> -1
        }
    }
}

private const val WORD_CHAR = "[\\p{L}\\p{N}_$]"

/**
 * Gives a matcher a character source that aborts once [deadlineNanos] passes or [aborted]
 * reports true. Java's regex engine calls `charAt` throughout backtracking, so a pattern
 * with runaway backtracking (a backreference like `(a+)+\1$`) becomes a bounded wait instead
 * of a freeze. The check is sampled so ordinary matching does not pay a clock read per char.
 *
 * Shared by the editor's find bar and the file walk, so both stop on the same signal.
 */
internal class DeadlineText(
    private val text: CharSequence,
    private val deadlineNanos: Long,
    private val aborted: () -> Boolean = { false }
) : CharSequence {
    private var reads = 0

    override val length: Int get() = text.length

    override fun get(index: Int): Char {
        if ((++reads and CHECK_MASK) == 0 && (System.nanoTime() > deadlineNanos || aborted())) {
            throw SearchTimeout()
        }
        return text[index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        text.subSequence(startIndex, endIndex)

    override fun toString(): String = text.toString()

    private companion object {
        const val CHECK_MASK = 0x3FF
    }
}

/** Thrown by [DeadlineText] when a match runs past its budget or the caller cancels it. */
internal class SearchTimeout : RuntimeException(null, null, false, false)
