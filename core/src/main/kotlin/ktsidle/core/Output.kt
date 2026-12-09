package ktsidle.core

import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.io.PrintStream
import ktsidle.core.protocol.Capture
import ktsidle.core.protocol.OutputChannel

/**
 * Receives a run's output while the run is still going (ADR-0046).
 *
 * Called from whichever thread the script prints on, which for a normal script is the thread
 * executing the request. An implementation that also writes to the protocol stream has to
 * serialise its own writes; the execution host does.
 *
 * Text arrives in chunks, and a chunk boundary is not necessarily a line boundary: the last
 * chunk of a run may well be a prompt without its newline.
 */
fun interface OutputSink {
    fun accept(channel: OutputChannel, text: String)
}

/**
 * Turns one stream's bytes into chunks (ADR-0046 §4).
 *
 * Two rules, both about what a person can watch happen:
 *
 * - **A line is a chunk.** Once a `\n` arrives, everything up to it is sent; `println` is the
 *   granularity a user understands.
 * - **A long line is sent anyway.** After [CHUNK_BYTES] or [FLUSH_MILLIS] the current buffer
 *   goes out without waiting for a newline, so a loop printing without line breaks does not
 *   turn the console into a slideshow — and a prompt printed before a blocking read is
 *   visible without the reader having to guess.
 *
 * A UTF-8 sequence is never split: cutting mid-character would send a replacement box that
 * no later chunk can repair.
 */
internal class ChunkedStream(
    private val channel: OutputChannel,
    private val sink: OutputSink,
    private val maxBytes: Int = Capture.MAX_STREAM_BYTES,
    private val chunkBytes: Int = CHUNK_BYTES,
    private val flushMillis: Long = FLUSH_MILLIS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) : OutputStream() {

    private val pending = ByteArrayOutputStream()
    private var emitted = 0
    private var truncated = false
    private var notified = false
    private var lastFlush = clock()

    init {
        // A chunk smaller than the widest UTF-8 sequence cannot be cut at a character
        // boundary; refusing the configuration beats smuggling in a replacement box.
        require(chunkBytes >= 4) { "chunkBytes 必须至少 4，实际 $chunkBytes" }
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, offset: Int, length: Int) {
        if (truncated || length <= 0) return
        pending.write(b, offset, length)
        // Lines first: a single write can hold several of them, and sending the unfinished
        // tail along with them would publish half a line early.
        drainLines()
        if (pending.size() == 0) return
        val now = clock()
        if (pending.size() >= chunkBytes || now - lastFlush >= flushMillis) drainAll()
    }

    /**
     * `flush` means "everything written so far is now readable": complete lines *and* the
     * partial one. A script that prints `"> "` and then blocks on `readLine()` depends on it —
     * the prompt has to be on screen before the reader is asked to answer it.
     */
    override fun flush() = drainAll()

    /**
     * Ends the stream: whatever is still buffered goes out, and a stream that hit the byte
     * ceiling gets one last line saying so. Runs after the script has finished, before the
     * response is written — the parent must never see a chunk after the terminating frame.
     */
    fun finish() {
        drainAll()
        if (truncated && !notified) {
            notified = true
            sink.accept(channel, TRUNCATED)
        }
    }

    /** Sends every completed line currently buffered, keeping the unfinished tail. */
    private fun drainLines() {
        val bytes = pending.toByteArray()
        if (bytes.isEmpty()) return
        val lastNewline = bytes.indexOfLast { it == '\n'.code.toByte() }
        if (lastNewline < 0) return
        pending.reset()
        pending.write(bytes, lastNewline + 1, bytes.size - lastNewline - 1)
        emit(bytes, lastNewline + 1)
    }

    /** Sends everything, minus a trailing incomplete character which stays for the next round. */
    private fun drainAll() {
        val bytes = pending.toByteArray()
        if (bytes.isEmpty()) return
        val cut = completePrefix(bytes, bytes.size)
        if (cut == 0) return
        pending.reset()
        pending.write(bytes, cut, bytes.size - cut)
        emit(bytes, cut)
    }

    /**
     * Sends [length] bytes, split into [chunkBytes] pieces, respecting the per-stream cap.
     * A piece that would cross the cap is trimmed at a character boundary and the rest is
     * dropped — the console shows what was sent and one line saying why it stops.
     */
    private fun emit(bytes: ByteArray, length: Int) {
        var start = 0
        while (start < length) {
            val room = (maxBytes - emitted).coerceAtLeast(0)
            if (room == 0) {
                truncated = true
                return
            }
            val wanted = minOf(chunkBytes, length - start, room)
            val cut = completePrefix(bytes, start + wanted) - start
            if (cut <= 0) {
                // Not even one character fits in what is left of the cap.
                truncated = true
                return
            }
            sink.accept(channel, String(bytes, start, cut, Charsets.UTF_8))
            emitted += cut
            start += cut
        }
        lastFlush = clock()
    }

    /** Longest prefix of [bytes] `[0, length)` that does not end inside a UTF-8 sequence. */
    private fun completePrefix(bytes: ByteArray, length: Int): Int {
        var end = length
        var continuations = 0
        while (end > 0 && continuations < 3 && (bytes[end - 1].toInt() and 0xC0) == 0x80) {
            end--
            continuations++
        }
        if (end == 0) return 0
        val lead = bytes[end - 1].toInt() and 0xFF
        val width = when {
            lead < 0x80 -> 1
            lead >= 0xF0 -> 4
            lead >= 0xE0 -> 3
            lead >= 0xC0 -> 2
            else -> return end // invalid lead byte: sending it is better than stalling forever
        }
        return if (end - 1 + width <= length) length else end - 1
    }

    internal companion object {
        /** Bytes per chunk when a line is longer than this. Frames stay far below the ceiling. */
        const val CHUNK_BYTES = 8 * 1024

        /** How long an unfinished line may sit before it is sent anyway. */
        const val FLUSH_MILLIS = 100L

        /** Said in the text the user is already reading, never as a separate notice. */
        const val TRUNCATED = "……（本次输出过长，已省略后续输出）……\n"
    }
}

/**
 * Collects one run's output either into text or straight into [sink] (ADR-0046).
 *
 * The two modes are exclusive on purpose: a run that streams reports empty text, so there is
 * never a moment where the console could print the same bytes twice.
 */
internal class RunOutput(private val sink: OutputSink?) {

    private val stdoutText = if (sink == null) ByteArrayOutputStream() else null
    private val stderrText = if (sink == null) ByteArrayOutputStream() else null
    private val stdoutChunks = sink?.let { ChunkedStream(OutputChannel.Stdout, it) }
    private val stderrChunks = sink?.let { ChunkedStream(OutputChannel.Stderr, it) }

    fun out(): PrintStream = PrintStream(stream(OutputChannel.Stdout), true, UTF_8)
    fun err(): PrintStream = PrintStream(stream(OutputChannel.Stderr), true, UTF_8)

    private fun stream(channel: OutputChannel): OutputStream = when (channel) {
        OutputChannel.Stdout -> stdoutChunks ?: stdoutText!!
        OutputChannel.Stderr -> stderrChunks ?: stderrText!!
    }

    /** Flushes both streams; called once, before the result leaves this process. */
    fun finish() {
        stdoutChunks?.finish()
        stderrChunks?.finish()
    }

    fun text(channel: OutputChannel): String = when (channel) {
        OutputChannel.Stdout -> stdoutText?.toString(Charsets.UTF_8)
        OutputChannel.Stderr -> stderrText?.toString(Charsets.UTF_8)
    } ?: ""

    private companion object {
        val UTF_8: String = Charsets.UTF_8.name()
    }
}
