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

    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun header(name: String, at: LocalTime = LocalTime.now()): String = header(Action.Run, name, at)

    fun header(action: Action, name: String, at: LocalTime = LocalTime.now()): String =
        "${action.prefix}$name  ${clock.format(at)} ——\n"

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

    /** A run that never produced a result at all: crashed, or the executor refused it. */
    fun ended(elapsed: Duration): String = "—— 结束  ${seconds(elapsed)} s ——\n"

    private fun seconds(elapsed: Duration): String = "%.2f".format(elapsed.toMillis() / 1000.0)
}
