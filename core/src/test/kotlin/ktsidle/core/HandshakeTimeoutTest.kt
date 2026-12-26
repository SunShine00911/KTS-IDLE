package ktsidle.core

import java.util.concurrent.CopyOnWriteArrayList
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS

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

    /**
     * A failed handshake must clean up everything that was spawned: the direct child, the
     * connection, and the per-child job holding grandchildren (ADR-0066).
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a failed handshake terminates the spawned process tree`() {
        val log = CopyOnWriteArrayList<String>()
        val session = ProcessSession(
            mainClass = "ktsidle.core.HandshakeGrandchildHostKt",
            startupTimeoutMs = 1_000,
            log = { line -> log += line }
        )
        var grandchild = -1L
        try {
            assertThrows(IllegalStateException::class.java) { session.start() }

            val reportDeadline = System.currentTimeMillis() + 5_000
            while (grandchild < 0 && System.currentTimeMillis() < reportDeadline) {
                grandchild = log.firstNotNullOfOrNull { line ->
                    GRANDCHILD.find(line)?.groupValues?.get(1)?.toLongOrNull()
                } ?: -1L
                if (grandchild < 0) Thread.sleep(20)
            }
            assertTrue(grandchild > 0, "the fake host never reported its grandchild: $log")

            val goneDeadline = System.currentTimeMillis() + 5_000
            while (System.currentTimeMillis() < goneDeadline && isAlive(grandchild)) Thread.sleep(20)
            assertTrue(!isAlive(grandchild), "grandchild $grandchild survived a failed handshake")
        } finally {
            session.close()
            if (grandchild > 0 && isAlive(grandchild)) {
                runCatching { ProcessHandle.of(grandchild).ifPresent { it.destroyForcibly() } }
            }
        }
    }

    private fun isAlive(pid: Long): Boolean =
        ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    private companion object {
        val GRANDCHILD = Regex("GRANDCHILD=(\\d+)")
    }
}
