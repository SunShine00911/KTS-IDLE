package ktsidle.app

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
    enum class Action(val label: String) {
        Run("运行"),
        Check("检查");

        val prefix: String get() = "—— $label "
    }

    /** Prefix the console uses to find block boundaries when trimming. */
    const val HEADER_PREFIX = "—— 运行 "

    const val CHECK_PREFIX = "—— 检查 "

    /**
     * Every block start, whichever action opened it. The console cuts on this: a Check that
     * were not recognised here would accumulate forever in a long session, because trimming
     * only ever removes whole blocks.
     */
    val BLOCK_START: Regex =
        Regex("(?m)^(?:" + Regex.escape(HEADER_PREFIX) + "|" + Regex.escape(CHECK_PREFIX) + ")")

    const val MAX_BLOCKS = 200

    /** How much of the argument list a header is allowed to take before the eye skips it. */
    private const val ARGS_LIMIT = 60

    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun header(name: String, at: LocalTime = LocalTime.now()): String = header(Action.Run, name, emptyList(), at)

    /**
     * The header carries the arguments the run actually used. Reproducing a run later — from
     * a screenshot, a log, a bug report — needs them: `—— 运行 demo.kts` alone cannot say why
     * the output differs between two presses of the same key.
     */
    fun header(
        action: Action,
        name: String,
        args: List<String> = emptyList(),
        at: LocalTime = LocalTime.now()
    ): String = buildString {
        append("${action.prefix}$name  ${clock.format(at)} ——\n")
        // Arguments go on their own line: inline they push the header past the console's
        // width and wrap in the middle of a quoted path, which is unreadable at exactly the
        // moment someone is trying to reproduce a run.
        arguments(args).takeIf { it.isNotEmpty() }?.let { append("   args=$it\n") }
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

    fun done(elapsed: Duration): String = done(Action.Run, elapsed)

    fun done(action: Action, elapsed: Duration): String = when (action) {
        Action.Run -> "—— 完成  ${seconds(elapsed)} s ——\n"
        // Nothing ran, so "完成" would imply something did. A clean compile is the news.
        Action.Check -> "—— 检查通过  ${seconds(elapsed)} s ——\n"
    }

    fun failed(errors: Int, elapsed: Duration): String = failed(Action.Run, errors, elapsed)

    fun failed(action: Action, errors: Int, elapsed: Duration): String = when (action) {
        Action.Run -> "—— 结束（$errors 个错误）  ${seconds(elapsed)} s ——\n"
        Action.Check -> "—— 检查失败（$errors 个错误）  ${seconds(elapsed)} s ——\n"
    }

    /**
     * The restart banner (ADR-0039): the line after which every variable from before is gone.
     *
     * Stop, Restart, a crash and a context change all converge on the core's "restarting"
     * state, so this one shape covers them all. [name] is null when no document had been
     * bound yet — the banner then just marks the moment.
     */
    fun restart(name: String?, at: LocalTime = LocalTime.now()): String {
        val who = if (name.isNullOrBlank()) "" else "$name  "
        return "—— 重启 $who${clock.format(at)} · 变量已清空 ——\n"
    }

    /** A run that never produced a result at all: crashed, or the executor refused it. */
    fun ended(elapsed: Duration): String = "—— 结束  ${seconds(elapsed)} s ——\n"

    private fun seconds(elapsed: Duration): String = "%.2f".format(elapsed.toMillis() / 1000.0)
}
