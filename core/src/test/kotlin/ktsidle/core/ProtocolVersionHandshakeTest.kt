package ktsidle.core

import ktsidle.core.protocol.PROTOCOL_VERSION
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * The version guard at the handshake (ADR-0050, ticket v6-01 §1).
 *
 * A v7 parent and a v6 child agree on every frame shape but one number, so the only moment the
 * difference can be caught is the handshake. Left to the first request, the user's symptom
 * would be "completion quietly stopped working" — the quiet path answers empty on any failure.
 * This case pins the failure at startup and pins the message that explains it.
 */
@Tag("process")
class ProtocolVersionHandshakeTest {

    @Test
    fun `an old child fails at the handshake and names both versions`() {
        val session = ProcessSession(mainClass = STALE_HOST, startupTimeoutMs = 20_000)
        try {
            val failure = assertThrows(IllegalStateException::class.java) { session.start() }
            val message = failure.message.orEmpty()

            assertTrue("协议版本不匹配" in message, "the failure must say what went wrong: $message")
            assertTrue("$PROTOCOL_VERSION" in message, "the expected version must be named: $message")
            assertTrue("${PROTOCOL_VERSION - 1}" in message, "the child's version must be named: $message")
            // Failing to start is also the state the user sees: not Ready, not a crashed child
            // recovering behind their back.
            assertTrue(session.state is SessionState.Unavailable, "state: ${session.state}")
        } finally {
            session.close()
        }
    }

    private companion object {
        /** `StaleHost.kt`'s file-level `main`, on this test classpath like every other fixture. */
        const val STALE_HOST = "ktsidle.core.StaleHostKt"
    }
}
