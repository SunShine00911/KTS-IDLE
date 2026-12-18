package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

/**
 * The real-process half of [SelfTest]. Running it starts a child JVM through the default
 * [ktsidle.core.ProcessSession], so it belongs behind `@Tag("process")` (ADR-0035); the
 * fake-session half stays in [SelfTestTest] and keeps running in `fastTest`.
 */
@Tag("process")
class SelfTestProcessTest {

    @Test
    fun `self test compiles and runs a script through the real core`() {
        val lines = mutableListOf<String>()

        val exitCode = SelfTest.run(out = { lines += it })

        assertEquals(0, exitCode, lines.joinToString("\n"))
        val text = lines.joinToString("\n")
        assertTrue(text.contains("KTS-IDLE"), text)
        assertTrue(text.contains("42"), text)
        assertTrue(text.contains("SELFTEST OK"), text)
    }
}
