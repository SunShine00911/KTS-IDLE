package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The bundle's self-check is the only thing that proves a trimmed runtime can still
 * compile scripts, so it is tested against the real execution core, not a fake.
 */
class SelfTestTest {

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
