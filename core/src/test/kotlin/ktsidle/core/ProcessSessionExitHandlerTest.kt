package ktsidle.core

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** ADR-0070: a child-exit handler that fails on its own still leaves a [ProcessSession] log line. */
class ProcessSessionExitHandlerTest {

    @Test
    fun `a throwing exit handler is logged instead of swallowed`() {
        val lines = mutableListOf<String>()
        var reached = false

        guardExitCallback({ lines += it }) {
            reached = true
            error("boom")
        }

        assertTrue(reached)
        assertTrue(
            lines.firstOrNull()?.startsWith("[session] child exit handler failed: java.lang.IllegalStateException: boom") == true,
            lines.toString()
        )
        assertTrue(lines.any { "ProcessSessionExitHandlerTest" in it }, "the log needs a stack: $lines")
    }

    @Test
    fun `an error in the exit handler is logged too`() {
        val lines = mutableListOf<String>()

        guardExitCallback({ lines += it }) { throw OutOfMemoryError("simulated") }

        assertTrue(
            lines.firstOrNull()?.startsWith("[session] child exit handler failed: java.lang.OutOfMemoryError: simulated") == true,
            lines.toString()
        )
    }
}
