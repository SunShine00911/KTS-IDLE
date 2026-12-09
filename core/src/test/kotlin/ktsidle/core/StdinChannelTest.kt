package ktsidle.core

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
     * A script that starts a thread reading `System.in` would otherwise leave two requests in
     * flight, and the window has no way to say which one an answer belongs to. Here both
     * readers take a byte of the *same* line: one question, served twice, rather than two
     * questions where the second answer could have overtaken the first.
     */
    @Test
    fun `only one question is outstanding at a time`() {
        val asked = AtomicInteger()
        val inFlight = AtomicInteger()
        val overlapped = AtomicBoolean(false)

        val stream = StdinChannel("", { _ ->
            asked.incrementAndGet()
            if (inFlight.incrementAndGet() > 1) overlapped.set(true)
            Thread.sleep(30)
            inFlight.decrementAndGet()
            if (asked.get() == 1) InputLine("first") else InputLine.EOF
        })

        val results = CopyOnWriteArrayList<Int>()
        val readers = List(2) { Thread { results += stream.read() } }
        readers.forEach { it.start() }
        readers.forEach { it.join(3_000) }

        assertFalse(overlapped.get(), "two reads were in flight at the same time")
        assertEquals(1, asked.get(), "the unread tail of a line must not trigger a second question")
        assertEquals(listOf('f'.code, 'i'.code).sorted(), results.toList().sorted())
    }
}
