package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The bundle's self-check is the only thing that proves a trimmed runtime can still
 * compile scripts, so the happy path runs against the real execution core.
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

    @Test
    fun `a broken core fails the self test instead of reporting success`() {
        val lines = mutableListOf<String>()
        val broken = FakeSession(
            scriptResult = ExecutionResult(
                "", "", errors = listOf(ScriptDiagnostic("Unresolved reference: nope", line = 1, column = 7))
            )
        )

        val exitCode = SelfTest.run(session = broken, out = { lines += it })

        assertEquals(1, exitCode)
        val text = lines.joinToString("\n")
        assertTrue(text.contains("Unresolved reference: nope (at 1,7)"), text)
        assertTrue(text.contains("SELFTEST FAILED"), text)
    }
}
