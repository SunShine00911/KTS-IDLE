package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.io.File
import java.util.concurrent.TimeUnit

@Tag("process")
class AcceptanceTest {

    @Test
    fun `plain usage is not an acceptance run`() {
        assertNull(AcceptanceOptions.parse(listOf("demo.kts")))
        assertNull(AcceptanceOptions.parse(emptyList()))
    }

    @Test
    fun `defaults point at the scripts shipped in the bundle`() {
        val options = AcceptanceOptions.parse(listOf("--acceptance"))!!

        assertEquals(File("examples/demo.kts"), options.script)
        assertEquals(File("examples/dependencies.kts"), options.dependencyScript)
        assertNull(options.screenshot)
    }

    @Test
    fun `positional script and named options are accepted in any order`() {
        val options = AcceptanceOptions.parse(
            listOf("--acceptance", "--screenshot=out/shot.png", "my.kts", "--dep=deps.kts")
        )!!

        assertEquals(File("my.kts"), options.script)
        assertEquals(File("deps.kts"), options.dependencyScript)
        assertEquals(File("out/shot.png"), options.screenshot)
    }

    @Test
    fun `unknown and empty options fail instead of being ignored`() {
        assertThrows(IllegalArgumentException::class.java) {
            AcceptanceOptions.parse(listOf("--acceptance", "--dep"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            AcceptanceOptions.parse(listOf("--acceptance", "--screenshot="))
        }
    }

    @Test
    @Timeout(value = 8, unit = TimeUnit.MINUTES)
    fun `the acceptance scenario runs on the shipped examples through the real core`() {
        val examples = examplesDirectory()
        assumeTrue(examples != null, "examples/ not found from ${System.getProperty("user.dir")}")

        val lines = mutableListOf<String>()
        val options = AcceptanceOptions(
            script = File(examples, "demo.kts"),
            dependencyScript = File(examples, "dependencies.kts")
        )

        // The execution process, not the in-process double: the scenario stops a runaway
        // script, which is exactly the thing an in-process session cannot do (ADR-0023).
        val session = ktsidle.core.ProcessSession()
        // The scenario edits documents, so it must not be able to write over the examples it
        // opens: an earlier harness version did exactly that.
        val shipped = options.script.readText() to options.dependencyScript.readText()
        val exitCode = try {
            Acceptance.run(session, options, out = { lines += it })
        } finally {
            session.close()
        }

        val transcript = lines.joinToString("\n")
        assertEquals(0, exitCode, transcript)
        assertEquals(shipped.first, options.script.readText(), "the run overwrote ${options.script.name}")
        assertEquals(
            shipped.second,
            options.dependencyScript.readText(),
            "the run overwrote ${options.dependencyScript.name}"
        )
        assertTrue(transcript.contains("ACCEPTANCE OK"), transcript)
        assertTrue(transcript.contains("REPL reused a script variable"), transcript)
        assertTrue(transcript.contains("reset dropped the variable"), transcript)
        assertTrue(transcript.contains("the example still runs after reset"), transcript)
        assertTrue(transcript.contains("reused the cached artifact without rewriting it"), transcript)
        // Ticket 13: the two things Check exists for. Without these the scenario could pass
        // while the compile-only path silently executed the document.
        assertTrue(transcript.contains("Check compiled without running the document"), transcript)
        assertTrue(transcript.contains("Check left the session variables alone"), transcript)
        // Ticket 11: S8's four entry points.
        assertTrue(transcript.contains("the status bar tracked the caret"), transcript)
        assertTrue(transcript.contains("Ctrl+wheel enlarged the text"), transcript)
        assertTrue(transcript.contains("Help opened the Kotlin documentation"), transcript)
        assertFalse(transcript.contains("ACCEPTANCE FAILED"), transcript)
    }

    /** Gradle runs tests with the module directory as the working directory. */
    private fun examplesDirectory(): File? {
        var directory: File? = File(System.getProperty("user.dir")).absoluteFile
        while (directory != null) {
            val script = File(directory, "examples/demo.kts")
            if (script.isFile) return script.parentFile
            directory = directory.parentFile
        }
        return null
    }
}
