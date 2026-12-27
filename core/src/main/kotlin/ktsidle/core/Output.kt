package ktsidle.core

import ktsidle.core.i18n.CoreText

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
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
 * Three rules, all about what a person can watch happen:
 *
 * - **A line is a chunk.** Once a `\n` arrives, everything up to it is sent; `println` is the
 *   granularity a user understands.
 * - **A partial line leaves when flushed, or when it grows too old or too long.** Flushing is
 *   the normal path (see below); [FLUSH_MILLIS] and [CHUNK_BYTES] are checked on the next
 *   write, so a stream nobody writes to again publishes its tail at [finish], not on a timer.
 * - **In practice the wait never happens.** The process-wide `PrintStream` is built with
 *   `autoFlush = true`, and `PrintStream` flushes the underlying stream after *every* write
 *   (JDK 21, `PrintStream.implWrite(byte[])` — unconditionally, newline or not). A prompt
 *   printed before a blocking read is therefore on screen before the script blocks, and no
 *   stream can sit on a partial line while the other one overtakes it.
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
        require(chunkBytes >= 4) { CoreText.format("core.output.chunkBytes", chunkBytes) }
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    @Synchronized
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
    @Synchronized
    override fun flush() = drainAll()

    /**
     * Ends the stream: whatever is still buffered goes out, and a stream that hit the byte
     * ceiling gets one last line saying so. Runs after the script has finished, before the
     * response is written — the parent must never see a chunk after the terminating frame.
     */
    @Synchronized
    fun finish() {
        drainAll()
        flushRemainder()
        if (truncated && !notified) {
            notified = true
            sink.accept(channel, TRUNCATED)
        }
    }

    /**
     * Publishes bytes still buffered as an unfinished UTF-8 sequence. Only the end of the run
     * may decode them as U+FFFD: mid-run a later write could still complete the character,
     * but here a partial write or a killed process would otherwise lose its tail silently.
     */
    private fun flushRemainder() {
        val bytes = pending.toByteArray()
        if (bytes.isEmpty()) return
        pending.reset()
        if (truncated || emitted >= maxBytes) {
            truncated = true
            return
        }
        sink.accept(channel, String(bytes, Charsets.UTF_8))
        emitted += bytes.size
        lastFlush = clock()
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
        val TRUNCATED: String get() = CoreText["core.output.truncated"]
    }
}

/**
 * Collects one run's output either into text or straight into [sink] (ADR-0046).
 *
 * The two modes are exclusive on purpose: a run that streams reports empty text, so there is
 * never a moment where the console could print the same bytes twice.
 */
internal class RunOutput(
    private val sink: OutputSink?,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 }
) {

    private val stdoutText = if (sink == null) ByteArrayOutputStream() else null
    private val stderrText = if (sink == null) ByteArrayOutputStream() else null
    private val stdoutChunks = sink?.let { ChunkedStream(OutputChannel.Stdout, it, clock = clock) }
    private val stderrChunks = sink?.let { ChunkedStream(OutputChannel.Stderr, it, clock = clock) }

    fun out(): PrintStream = PrintStream(stream(OutputChannel.Stdout), true, UTF_8)
    fun err(): PrintStream = PrintStream(stream(OutputChannel.Stderr), true, UTF_8)

    private fun stream(channel: OutputChannel): OutputStream = when (channel) {
        OutputChannel.Stdout -> stdoutChunks ?: stdoutText!!
        OutputChannel.Stderr -> stderrChunks ?: stderrText!!
    }

    /** Publishes what has been produced so far without ending either stream. */
    fun flush() {
        stdoutChunks?.flush()
        stderrChunks?.flush()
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

/**
 * Where a run's standard input comes from while it is running (ADR-0046 §5).
 *
 * [read] blocks until the user answers. There is no timeout on purpose: a script waiting
 * for input is legitimate, and treating a slow reader as a failure turns "think for a
 * minute" into an error. Stop remains the way out.
 */
fun interface InputSource {
    fun read(prompt: String?): InputLine
}

/**
 * One answer to [InputSource.read]. [text] may be empty — an empty line is a line; only
 * [eof] ends the stream.
 */
data class InputLine(val text: String?, val eof: Boolean = false) {
    companion object {
        val EOF = InputLine(null, eof = true)
    }
}

/**
 * What a run can talk to (ADR-0046): output chunks out, input lines in.
 *
 * A class rather than two more parameters because [KtsSession.executeScript] already carries
 * source, path, args and stdin; five is where an argument list stops being readable.
 */
class RunStreams(val output: OutputSink? = null, val input: InputSource? = null)

/**
 * Builds the stream one run reads from: the text it was given, then — in the execution
 * process — whatever the window supplies (ADR-0037, ADR-0046 §5).
 *
 * A factory rather than a stream because every request gets its own cursor over the text,
 * and because the process-wide `System.in` has to be put back afterwards.
 */
fun interface StdinSource {
    fun open(preset: String, flush: () -> Unit): InputStream
}

/** Text-only input: the in-process default, and exactly what v0.1 offered. */
object TextStdin : StdinSource {
    override fun open(preset: String, flush: () -> Unit): InputStream =
        ByteArrayInputStream(preset.toByteArray(Charsets.UTF_8))
}

/**
 * `System.in` for a script in the execution process (ADR-0046 §5).
 *
 * Preset text first — `Ctrl+F5` still means what it meant (ADR-0037) — then one read request
 * per line. `System.in` is byte-oriented while the handshake is line-oriented, so this turns
 * a line into `text + "\n"` and hands it out in pieces; a read that would block returns only
 * when the next line (or end of stream) is actually known.
 *
 * Both read entry points are `synchronized`: a script that starts a thread which reads too
 * would otherwise have two outstanding requests, and the window would have no way to say
 * which one it is answering.
 */
class StdinChannel(
    preset: String,
    private val answer: (prompt: String?) -> InputLine,
    private val flushOutput: () -> Unit = {}
) : InputStream() {

    /**
     * The request's own thread. A thread the script left behind may still hold this stream
     * after a later run has installed a fresh [System.in]; its read is answered with EOF
     * without consuming a line and — crucially — without marking the owner's stream ended
     * (ADR-0069). Only the thread that opened the channel may ask the window for input.
     */
    private val owner = Thread.currentThread()

    private val preset = ByteArrayInputStream(preset.toByteArray(Charsets.UTF_8))
    private var line = ByteArray(0)
    private var offset = 0
    private var ended = false

    @Synchronized
    override fun read(): Int {
        if (Thread.currentThread() !== owner) return -1
        if (!ensureBuffered()) return -1
        return line[offset++].toInt() and 0xFF
    }

    @Synchronized
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (Thread.currentThread() !== owner) return -1
        if (len == 0) return 0
        if (!ensureBuffered()) return -1
        val count = minOf(len, line.size - offset)
        System.arraycopy(line, offset, b, off, count)
        offset += count
        return count
    }

    @Synchronized
    override fun available(): Int =
        if (Thread.currentThread() === owner) line.size - offset + preset.available() else 0

    /** True when at least one unread byte is in hand; false at the end of the stream. */
    private fun ensureBuffered(): Boolean {
        while (offset >= line.size) {
            if (preset.available() > 0) {
                val block = ByteArray(preset.available())
                val count = preset.read(block)
                if (count > 0) {
                    line = block.copyOf(count)
                    offset = 0
                    continue
                }
            }
            if (ended || !fetch()) return false
        }
        return true
    }

    /** Asks for one line. False means the stream is over. */
    private fun fetch(): Boolean {
        // The prompt the script printed is still in the output buffer: publish it before
        // asking the user to answer something they cannot see.
        flushOutput()
        val reply = answer(null)
        if (reply.eof || reply.text == null) {
            ended = true
            return false
        }
        line = (reply.text + "\n").toByteArray(Charsets.UTF_8)
        offset = 0
        return true
    }
}
