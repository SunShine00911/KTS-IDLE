package ktsidle.core

import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/** A host that accepts but never answers the handshake must not hold the session forever. */
@Tag("process")
class HandshakeTimeoutTest {

    @Test
    fun `a silent host times out with the start-up budget`() {
        val session = ProcessSession(mainClass = "ktsidle.core.SilentHostKt", startupTimeoutMs = 500)
        try {
            val started = System.nanoTime()
            assertThrows(IllegalStateException::class.java) { session.start() }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000

            assertTrue(elapsedMs < 10_000, "the handshake waited $elapsedMs ms instead of timing out")
            assertTrue(session.state is SessionState.Unavailable, "state: ${session.state}")
        } finally {
            session.close()
        }
    }
}
