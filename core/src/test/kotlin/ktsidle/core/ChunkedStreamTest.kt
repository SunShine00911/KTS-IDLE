package ktsidle.core

import ktsidle.core.protocol.OutputChannel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How a run's bytes become chunks (ADR-0046 §4).
 *
 * The rules are small and every one of them is something a user can see: a line appears when
 * it is printed, a prompt without a newline still appears, and a loop that never prints a
 * newline does not arrive one frame per byte.
 */
class ChunkedStreamTest {

    private val text = StringBuilder()
    private val sink = OutputSink { _, chunk -> text.append(chunk) }

    private fun stream(
        maxBytes: Int = 1024 * 1024,
        chunkBytes: Int = 1024,
        clock: () -> Long = { 0 }
    ) = ChunkedStream(
        channel = OutputChannel.Stdout,
        sink = sink,
        maxBytes = maxBytes,
        chunkBytes = chunkBytes,
        flushMillis = 100,
        clock = clock
    )

    @Test
    fun `a completed line leaves as soon as the newline arrives`() {
        val stream = stream()

        stream.write("first\nsecond\nthird".toByteArray())

        assertEquals("first\nsecond\n", text.toString(), "only complete lines should have gone")
    }

    @Test
    fun `an unfinished line waits for the end of the run`() {
        val stream = stream()

        stream.write("a prompt without a newline".toByteArray())

        assertEquals("", text.toString(), "nothing is complete yet")

        stream.finish()

        assertEquals("a prompt without a newline", text.toString())
    }

    /**
     * The prompt case: a script prints `"> "` and then blocks reading. Waiting for the end of
     * the run would mean the user has to type into a prompt they cannot see.
     */
    @Test
    fun `flush publishes a partial line without ending the stream`() {
        val stream = stream()

        stream.write("> ".toByteArray())
        stream.flush()

        assertEquals("> ", text.toString())
    }

    @Test
    fun `a line longer than the chunk size goes out anyway`() {
        val stream = stream(chunkBytes = 4)

        stream.write("abcdefghij".toByteArray())

        assertTrue(text.isNotEmpty(), "a long line must not wait for a newline")
        assertEquals("abcdefghij", text.toString(), "pieces must reassemble in order")
    }

    /**
     * The interval is checked on the next write, not by a timer — and on the `PrintStream`
     * path every write flushes anyway, so this branch only matters for a stream written to
     * directly. The name says which of the two it checks.
     */
    @Test
    fun `a line older than the interval goes out on the next write`() {
        var now = 0L
        val stream = stream(clock = { now })

        stream.write("abc".toByteArray())
        assertEquals("", text.toString())

        now = 150
        stream.write("d".toByteArray())

        assertEquals("abcd", text.toString(), "100 ms without a newline is long enough to show it")
    }

    /**
     * Cutting inside a UTF-8 sequence would send half a character: the parent would draw a
     * replacement box, and no later chunk could take it back. 3000 汉字 is 9000 bytes, so the
     * 8 KB boundary lands in the middle of the 2731st one.
     */
    @Test
    fun `a multi-byte character is never split across chunks`() {
        val stream = stream(chunkBytes = ChunkedStream.CHUNK_BYTES)
        val original = "中".repeat(3000) + "\n"

        stream.write(original.toByteArray(Charsets.UTF_8))
        stream.finish()

        assertEquals(original, text.toString())
        assertTrue('\uFFFD' !in text, "a replacement box means a character was cut in half")
    }

    @Test
    fun `an incomplete utf-8 tail at the end of the run becomes a replacement character`() {
        val stream = stream()

        stream.write(byteArrayOf('o'.code.toByte(), 'k'.code.toByte(), 0xE4.toByte()))
        stream.finish()

        assertEquals("ok\uFFFD", text.toString(), "the truncated tail must not be dropped silently")
    }

    @Test
    fun `a lone continuation byte at the end of the run is published`() {
        val stream = stream()

        stream.write(byteArrayOf(0x80.toByte()))
        stream.finish()

        assertEquals("\uFFFD", text.toString())
    }

    /** A chunk size smaller than one code point cannot be honoured; say so instead of cutting. */
    @Test
    fun `a chunk size too small for one character is refused`() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            stream(chunkBytes = 3)
        }
    }

    @Test
    fun `the byte ceiling stops the stream and says so exactly once`() {
        val stream = stream(maxBytes = 10, chunkBytes = 4)

        stream.write("x".repeat(10).toByteArray())
        stream.write("more".toByteArray())
        stream.finish()
        stream.finish() // a second call must not add a second marker

        assertTrue(text.startsWith("x".repeat(10)), "the head within the cap must survive")
        assertEquals(1, text.split(ChunkedStream.TRUNCATED).size - 1, "the marker appeared twice: $text")
        assertTrue(text.endsWith(ChunkedStream.TRUNCATED))
    }

    @Test
    fun `empty writes change nothing`() {
        val stream = stream()

        stream.write(ByteArray(0))
        stream.finish()

        assertEquals("", text.toString())
    }

    @Test
    fun `flush from another thread never corrupts bytes a writer is buffering`() {
        val stream = stream(maxBytes = 10 * 1024 * 1024, chunkBytes = 64)
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val writer = Thread {
            try {
                repeat(2_000) { stream.write("line$it\n".toByteArray()) }
                stream.finish()
            } catch (failure: Throwable) {
                errors += failure
            }
        }
        val flusher = Thread {
            try {
                repeat(20_000) { stream.flush() }
            } catch (failure: Throwable) {
                errors += failure
            }
        }
        writer.start()
        flusher.start()
        writer.join()
        flusher.join()

        assertTrue(errors.isEmpty(), "concurrent write and flush threw: $errors")
        val lines = text.toString().lines().filter { it.isNotEmpty() }
        assertEquals((0 until 2_000).map { "line$it" }, lines)
    }
}
