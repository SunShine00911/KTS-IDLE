package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The bundle's self-check is the only thing that proves a trimmed runtime can still
 * compile scripts. The real-process run lives in [SelfTestProcessTest] behind
 * `@Tag("process")`; this half injects a fake session and stays in the fast suite.
 */
class SelfTestTest {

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
