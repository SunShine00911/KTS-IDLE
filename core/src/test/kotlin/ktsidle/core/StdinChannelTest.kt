package ktsidle.core

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * `System.in` inside the execution process (ADR-0046 §5), exercised as a plain in-memory pipe.
 *
 * The handshake over the wire is tested in [ProcessSessionTest]; what belongs here is the
 * awkward part of making a byte stream out of a line-oriented conversation — where the preset
 * text ends and the window begins, what an empty answer means, and how many questions may be
 * outstanding at once.
 */
class StdinChannelTest {

    private fun drained(stream: StdinChannel): String = stream.readBytes().toString(Charsets.UTF_8)

    @Test
    fun `preset text is read before anything is asked`() {
        val asked = AtomicInteger()

        val stream = StdinChannel("ada\n", { _ ->
            asked.incrementAndGet()
            InputLine.EOF
        })

        val preset = ByteArray(4)
        assertEquals(4, stream.read(preset, 0, 4))
        assertEquals("ada\n", String(preset, Charsets.UTF_8))
        assertEquals(0, asked.get(), "the window was asked for input the run already had")

        assertEquals(-1, stream.read(), "past the preset the stream has nothing left to give")
        assertEquals(1, asked.get())
    }

    @Test
    fun `an answer arrives as a line with its newline`() {
        val answers = ArrayDeque(listOf(InputLine("你好"), InputLine.EOF))
        val stream = StdinChannel("", { _ -> answers.removeFirst() })

        assertEquals("你好\n", drained(stream), "a line without its newline is not a line to readLine()")
    }

    @Test
    fun `a byte at a time and a block at a time see the same text`() {
        val stream = StdinChannel("", { _ -> InputLine("abc") })

        val block = ByteArray(2)
        assertEquals(2, stream.read(block, 0, 2))
        assertEquals("ab", String(block, Charsets.UTF_8))
        assertEquals('c'.code, stream.read(), "the rest of the line must still be there")
    }

    @Test
    fun `end of stream is -1 and stays -1`() {
        val asked = AtomicInteger()

        val stream = StdinChannel("", { _ ->
            asked.incrementAndGet()
            InputLine.EOF
        })

        assertEquals(-1, stream.read())
        assertEquals(-1, stream.read(), "end of stream must be sticky")
        assertEquals(1, asked.get(), "the window was asked again after it had already said EOF")
    }

    @Test
    fun `an empty answer is a line, not the end`() {
        val answers = ArrayDeque(listOf(InputLine(""), InputLine.EOF))
        val stream = StdinChannel("", { _ -> answers.removeFirst() })

        assertEquals("\n", drained(stream), "an empty line has to reach readLine() as an empty line")
    }

    /**
     * A script that prints `"> "` before reading needs that prompt on screen while it waits,
     * so the output buffer is published *before* the question leaves for the window.
     */
    @Test
    fun `the prompt is flushed before the question is asked`() {
        val order = CopyOnWriteArrayList<String>()

        val stream = StdinChannel(
            "",
            { _ ->
                order += "ask"
                InputLine.EOF
            },
            flushOutput = { order += "flush" }
        )

        stream.read()

        assertEquals(listOf("flush", "ask"), order.toList())
    }

    /**
     * A thread the script left behind may resolve the process-wide `System.in` after a later
     * run installed a fresh channel. It must get EOF without asking the window or marking
     * that run's stream ended; otherwise the real reader silently loses its first answer
     * (ADR-0069). Only the thread that opened this channel may draw from it.
     */
    @Test
    fun `a foreign thread gets EOF without consuming the owner's next line`() {
        val owner = Thread.currentThread()
        val asked = AtomicInteger()
        val stream = StdinChannel("", { _ ->
            asked.incrementAndGet()
            if (Thread.currentThread() === owner && asked.get() == 1) InputLine("first") else InputLine.EOF
        })

        val foreignResult = AtomicInteger(0)
        val foreign = Thread { foreignResult.set(stream.read()) }
        foreign.start()
        foreign.join(3_000)

        assertEquals(-1, foreignResult.get(), "a thread that does not own the run must get EOF")
        assertEquals(0, asked.get(), "a foreign read must not reach the window")
        assertEquals("first\n", drained(stream), "the owner's stream must still have its line")
        assertEquals(2, asked.get(), "the owner asked for its line and then for EOF")
    }
}
