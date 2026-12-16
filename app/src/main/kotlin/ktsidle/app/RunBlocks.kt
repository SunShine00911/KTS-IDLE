package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * The grey lines that bracket one run in the console (ticket 06).
 *
 * Three presses of F5 used to produce output glued end to end, with no way to tell where
 * one run stopped. A block is delimited by a header naming the document and a footer saying
 * how long it took; the console trims whole blocks, never half of one.
 *
 * Ticket 13 added Check, which is not a run: it produces diagnostics and no output, and
 * saying "完成" for it would read as if the script had executed. It gets its own wording but
 * the same bracketing, so it is trimmed by the console like any other block.
 */
object RunBlocks {

    /** Which action opened a block. The wording of every line around it depends on this. */
    enum class Action(val labelKey: String) {
        Run("run.actionRun"),
        Check("run.actionCheck")
    }

    /** `—— 运行 ` / `—— Run ` — the prefix the console looks for at a block boundary. */
    fun prefix(action: Action, text: AppText = UiText.current): String =
        text.format("run.prefix", text[action.labelKey])

    /** Prefix the console uses to find block boundaries when trimming. */
    val HEADER_PREFIX: String get() = prefix(Action.Run)

    val CHECK_PREFIX: String get() = prefix(Action.Check)

    const val MAX_BLOCKS = 200

    /** Every block start of [text]'s language; null-language callers get the current one. */
    fun blockStart(text: AppText): Regex =
        Regex(
            "(?m)^(?:" + Regex.escape(prefix(Action.Run, text)) + "|" + Regex.escape(prefix(Action.Check, text)) + ")"
        )

    /**
     * Every block start, whichever action opened it. The console cuts on this: a Check that
     * were not recognised here would accumulate forever in a long session, because trimming
     * only ever removes whole blocks.
     */
    val BLOCK_START: Regex get() = blockStart(UiText.current)

    /** How much of the argument list a header is allowed to take before the eye skips it. */
    private const val ARGS_LIMIT = 60

    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun header(name: String, at: LocalTime = LocalTime.now(), text: AppText = UiText.current): String =
        header(Action.Run, name, emptyList(), at, text)

    /**
     * The header carries the arguments the run actually used. Reproducing a run later — from
     * a screenshot, a log, a bug report — needs them: `—— 运行 demo.kts` alone cannot say why
     * the output differs between two presses of the same key.
     */
    fun header(
        action: Action,
        name: String,
        args: List<String> = emptyList(),
        at: LocalTime = LocalTime.now(),
        text: AppText = UiText.current
    ): String = buildString {
        append(text.format("run.header", text[action.labelKey], name, clock.format(at)))
        // Arguments go on their own line: inline they push the header past the console's
        // width and wrap in the middle of a quoted path, which is unreadable at exactly the
        // moment someone is trying to reproduce a run.
        arguments(args).takeIf { it.isNotEmpty() }?.let { append(text.format("run.headerArgs", it)) }
    }

    /**
     * `args=["--input", "a.txt"]`, or nothing at all when there were none — an empty `args=[]`
     * on every ordinary run would be noise pretending to be information. Long lists are cut in
     * the middle and keep their closing bracket, so the line still reads as a list.
     */
    fun arguments(args: List<String>): String {
        if (args.isEmpty()) return ""
        val rendered = args.joinToString(", ", "[", "]") { "\"" + escape(it) + "\"" }
        return if (rendered.length <= ARGS_LIMIT) rendered else rendered.take(ARGS_LIMIT - 2) + "…]"
    }

    private fun escape(argument: String): String = argument.replace("\\", "\\\\").replace("\"", "\\\"")

    fun done(elapsed: Duration, text: AppText = UiText.current): String = done(Action.Run, elapsed, text)

    fun done(action: Action, elapsed: Duration, text: AppText = UiText.current): String = when (action) {
        Action.Run -> text.format("run.done", seconds(elapsed))
        // Nothing ran, so "完成" would imply something did. A clean compile is the news.
        Action.Check -> text.format("run.checkPassed", seconds(elapsed))
    }

    fun failed(errors: Int, elapsed: Duration, text: AppText = UiText.current): String =
        failed(Action.Run, errors, elapsed, text)

    fun failed(action: Action, errors: Int, elapsed: Duration, text: AppText = UiText.current): String =
        when (action) {
            Action.Run -> text.format("run.failed", errors, seconds(elapsed))
            Action.Check -> text.format("run.checkFailed", errors, seconds(elapsed))
        }

    /**
     * The restart banner (ADR-0039): the line after which every variable from before is gone.
     *
     * Stop, Restart, a crash and a context change all converge on the core's "restarting"
     * state, so this one shape covers them all. [name] is null when no document had been
     * bound yet — the banner then just marks the moment.
     */
    fun restart(name: String?, at: LocalTime = LocalTime.now(), text: AppText = UiText.current): String {
        val who = if (name.isNullOrBlank()) "" else "$name  "
        return text.format("run.restart", who, clock.format(at))
    }

    /** A run that never produced a result at all: crashed, or the executor refused it. */
    fun ended(elapsed: Duration, text: AppText = UiText.current): String =
        text.format("run.ended", seconds(elapsed))

    private fun seconds(elapsed: Duration): String = "%.2f".format(elapsed.toMillis() / 1000.0)
}
