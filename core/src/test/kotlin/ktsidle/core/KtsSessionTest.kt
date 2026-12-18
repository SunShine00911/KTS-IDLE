package ktsidle.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File

/** Tests at the agreed seam: the public session interface, never compiler internals (ADR-0011). */
class KtsSessionTest {

    private val session: KtsSession = DefaultKtsSession()

    /**
     * ADR-0024: the core refuses to run a document with no path — an unsaved document has no
     * `__FILE__`. Tests are documents without a window, so they hand every run a stable path.
     */
    private val scriptPath = File("build/tmp/ktsidle-test/main.kts").absolutePath

    private fun KtsSession.runScript(source: String) = executeScript(source, scriptPath)

    @Test
    fun `script with println returns its output`() {
        val result = session.runScript("""println("hello from kts")""")

        assertEquals("hello from kts", result.stdout.trim())
        assertEquals("", result.stderr.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }

    @Test
    fun `runtime exception is returned as diagnostic`() {
        val result = session.runScript("throw IllegalStateException(\"boom\")")

        assertTrue(result.errors.any { "boom" in it.message }, "expected a diagnostic describing the failure")
    }

    @Test
    fun `compile error is returned as diagnostic`() {
        val result = session.runScript("""val x: Int = "not an int"""")

        assertTrue(result.errors.any { "type mismatch" in it.message.lowercase() }, "expected a type mismatch diagnostic")
    }

    @Tag("network")
    @Test
    fun `DependsOn resolves from the default mirror without a Repository declaration`() {
        // ADR-0014: the host injects the Aliyun mirror so scripts only need @file:DependsOn.
        val source = """
            @file:DependsOn("org.apache.commons:commons-lang3:3.14.0")
            import org.apache.commons.lang3.StringUtils
            println(StringUtils.reverse("KTS-IDLE"))
        """.trimIndent()

        val result = session.runScript(source)

        assertEquals("ELDI-STK", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }

    @Tag("network")
    @Test
    fun `diagnostic line numbers map back to user source after repository injection`() {
        // One line is injected before user source; a compile error on user line 1 must
        // still report line 1, not line 2.
        val result = session.runScript("""val x: Int = "not an int"""")

        val diagnostic = result.errors.first { "type mismatch" in it.message.lowercase() }
        assertEquals(1, diagnostic.line, "compile error should point at user line 1")
    }

    @Tag("network")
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

        val result = session.runScript(source)

        val diagnostic = result.errors.first { "type mismatch" in it.message.lowercase() }
        assertEquals(3, diagnostic.line, "user-declared repo means no injected line; error should be on line 3")
    }

    @Test
    fun `compile diagnostics drop the severity prefix`() {
        val result = DefaultKtsSession().runScript("missingName + 1")

        assertTrue(result.errors.isNotEmpty(), "expected a diagnostic")
        assertTrue(result.errors.any { "Unresolved" in it.message }, "got ${result.errors}")
        assertTrue(
            result.errors.none { it.message.startsWith("ERROR ") || it.message.startsWith("WARNING ") },
            "severity words belong to the UI: ${result.errors}"
        )
    }

    @Test
    fun `evaluate returns the value and its type`() {
        val result = session.evaluate("2 + 3")

        assertEquals("5", result.value)
        assertEquals("kotlin.Int", result.valueType)
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }

    @Test
    fun `evaluate captures output as well as the result value`() {
        val result = session.evaluate("""println("from repl"); 7""")

        assertEquals("from repl", result.stdout.trim())
        assertEquals("7", result.value)
    }

    @Test
    fun `script variables remain visible to later evaluations`() {
        val script = session.runScript("val answer = 42")
        assertTrue(script.errors.isEmpty(), "script failed: ${script.errors}")

        assertEquals("43", session.evaluate("answer + 1").value)
    }

    @Test
    fun `consecutive evaluations share session state`() {
        session.evaluate("val counter = 1")

        assertEquals("2", session.evaluate("counter + 1").value)
        assertEquals("3", session.evaluate("counter + 2").value)
    }

    @Tag("network")
    @Test
    fun `reset clears variables but leaves dependencies usable again`() {
        session.runScript(
            """
            @file:DependsOn("org.apache.commons:commons-lang3:3.14.0")
            import org.apache.commons.lang3.StringUtils
            val greeting = StringUtils.reverse("KTS-IDLE")
            """.trimIndent()
        )
        assertEquals("ELDI-STK", session.evaluate("greeting").value)

        session.reset()

        val afterReset = session.evaluate("greeting")
        assertTrue(
            afterReset.errors.any { "greeting" in it.message },
            "reset should make the old variable unresolved, got ${afterReset.errors}"
        )

        // Observable proof through the seam that the on-disk cache survived reset:
        // point at a nonexistent repository, so a fresh download cannot succeed.
        val reloaded = session.runScript(
            """
            @file:Repository("file:///D:/kts-idle-does-not-exist")
            @file:DependsOn("org.apache.commons:commons-lang3:3.14.0")
            import org.apache.commons.lang3.StringUtils
            println(StringUtils.reverse("IDLE"))
            """.trimIndent()
        )
        assertEquals("ELDI", reloaded.stdout.trim())
        assertTrue(reloaded.errors.isEmpty(), "dependency should still resolve after reset, got ${reloaded.errors}")
    }

    @Test
    fun `top level import works in real kts script`() {
        val result = session.runScript(
            """
            import java.time.LocalDate
            println(LocalDate.of(2026, 12, 1).year)
            """.trimIndent()
        )

        assertEquals("2026", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }
}
