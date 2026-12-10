package ktsidle.core

import ktsidle.core.protocol.OutputChannel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * What a person watching a run actually sees, stream by stream (ADR-0046 §3, §4).
 *
 * The two streams are turned into chunks separately — there is no merge at the write end, as
 * §3 prescribes. Order still holds, but not because of the chunker: the `PrintStream` the
 * script writes through is created with `autoFlush = true`, and `PrintStream.implWrite(byte[])`
 * flushes the underlying stream after **every** write (JDK 21 `PrintStream.java:645`). A
 * partial line therefore never survives the call that wrote it, and the next line on the
 * other stream cannot overtake it.
 *
 * These tests pin that, so a later change to the autoFlush flag or to the chunker has to
 * face the consequence instead of quietly reordering the console.
 */
class RunOutputTest {

    private val chunks = mutableListOf<Pair<OutputChannel, String>>()

    /**
     * A stopped clock. With real time, a slow class load can put 100 ms between two lines and
     * the interval rule would publish the unfinished line on its own — hiding who published it.
     */
    private val output = RunOutput(OutputSink { channel, text -> chunks += channel to text }) { 0 }

    /** `println` uses the platform separator; asserting `\n` would only pass on Unix. */
    private val nl = System.lineSeparator()

    @Test
    fun `a partial line goes out before the other stream's line`() {
        output.out().print("loading")
        output.err().println("failed")

        assertEquals(
            listOf(
                OutputChannel.Stdout to "loading",
                OutputChannel.Stderr to "failed$nl"
            ),
            chunks,
            "the error was written second but arrived first"
        )
    }

    /** The same rule the other way round: neither stream is the special case. */
    @Test
    fun `order holds when stderr holds the partial line`() {
        output.err().print("warning: ")
        output.out().println("done")

        assertEquals(
            listOf(
                OutputChannel.Stderr to "warning: ",
                OutputChannel.Stdout to "done$nl"
            ),
            chunks
        )
    }

    /** `print` with no newline reaches the console at once — no waiting for the next write. */
    @Test
    fun `a partial line without a newline is published by the write that produced it`() {
        output.out().print("loading")

        assertEquals(listOf(OutputChannel.Stdout to "loading"), chunks)
    }

    /** Ending the run publishes nothing twice. */
    @Test
    fun `finishing does not repeat what was already published`() {
        output.out().print("loading")
        output.err().println("failed")
        output.finish()

        assertEquals(
            listOf(
                OutputChannel.Stdout to "loading",
                OutputChannel.Stderr to "failed$nl"
            ),
            chunks
        )
    }

    /** Complete lines keep their order and carry no empty chunk from the other stream. */
    @Test
    fun `complete lines arrive in the order they were written`() {
        output.out().println("one")
        output.err().println("two")

        assertEquals(
            listOf(
                OutputChannel.Stdout to "one$nl",
                OutputChannel.Stderr to "two$nl"
            ),
            chunks
        )
    }
}
