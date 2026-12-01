package ktsidle.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Tests at the agreed seam: the public session interface, never compiler internals (ADR-0011). */
class KtsSessionTest {

    private val session: KtsSession = DefaultKtsSession()

    @Test
    fun `script with println returns its output`() {
        val result = session.executeScript("""println("hello from kts")""")

        assertEquals("hello from kts", result.stdout.trim())
        assertEquals("", result.stderr.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }

    @Test
    fun `runtime exception is returned as diagnostic`() {
        val result = session.executeScript("throw IllegalStateException(\"boom\")")

        assertTrue(result.errors.any { "boom" in it.message }, "expected a diagnostic describing the failure")
    }

    @Test
    fun `compile error is returned as diagnostic`() {
        val result = session.executeScript("""val x: Int = "not an int"""")

        assertTrue(result.errors.any { "type mismatch" in it.message.lowercase() }, "expected a type mismatch diagnostic")
    }

    @Test
    fun `DependsOn resolves from the default mirror without a Repository declaration`() {
        // ADR-0014: the host injects the Aliyun mirror so scripts only need @file:DependsOn.
        val source = """
            @file:DependsOn("org.apache.commons:commons-lang3:3.14.0")
            import org.apache.commons.lang3.StringUtils
            println(StringUtils.reverse("KTS-IDLE"))
        """.trimIndent()

        val result = session.executeScript(source)

        assertEquals("ELDI-STK", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }

    @Test
    fun `diagnostic line numbers map back to user source after repository injection`() {
        // One line is injected before user source; a compile error on user line 1 must
        // still report line 1, not line 2.
        val result = session.executeScript("""val x: Int = "not an int"""")

        val diagnostic = result.errors.first { "type mismatch" in it.message.lowercase() }
        assertEquals(1, diagnostic.line, "compile error should point at user line 1")
    }

    @Test
    fun `script declared Repository is respected without injection`() {
        // ADR-0014: when the script declares its own repository, the host must not
        // inject the default mirror. This exercises the no-injection branch and its
        // zero line offset (a compile error on user line 3 must report line 3).
        val source = """
            @file:Repository("https://maven.aliyun.com/repository/public/")
            @file:DependsOn("org.apache.commons:commons-lang3:3.14.0")
            val bad: Int = "wrong"
        """.trimIndent()

        val result = session.executeScript(source)

        val diagnostic = result.errors.first { "type mismatch" in it.message.lowercase() }
        assertEquals(3, diagnostic.line, "user-declared repo means no injected line; error should be on line 3")
    }

    @Test
    fun `top level import works in real kts script`() {
        val result = session.executeScript(
            """
            import java.time.LocalDate
            println(LocalDate.of(2026, 12, 1).year)
            """.trimIndent()
        )

        assertEquals("2026", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }
}
