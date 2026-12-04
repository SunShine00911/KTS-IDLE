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
 */
object RunBlocks {

    /** Prefix the console uses to find block boundaries when trimming. */
    const val HEADER_PREFIX = "—— 运行 "

    const val MAX_BLOCKS = 200

    private val clock = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun header(name: String, at: LocalTime = LocalTime.now()): String = "$HEADER_PREFIX$name  ${clock.format(at)} ——\n"

    fun done(elapsed: Duration): String = "—— 完成  ${seconds(elapsed)} s ——\n"

    fun failed(errors: Int, elapsed: Duration): String =
        "—— 结束（$errors 个错误）  ${seconds(elapsed)} s ——\n"

    /** A run that never produced a result at all: crashed, or the executor refused it. */
    fun ended(elapsed: Duration): String = "—— 结束  ${seconds(elapsed)} s ——\n"

    private fun seconds(elapsed: Duration): String = "%.2f".format(elapsed.toMillis() / 1000.0)
}
