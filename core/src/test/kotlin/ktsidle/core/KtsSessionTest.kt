package ktsidle.core

import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tests at the agreed seam: the public session interface, never compiler internals. */
class KtsSessionTest {

    private val session: KtsSession = DefaultKtsSession()

    fun `script with println returns its output`() {
        val result = session.executeScript("""println("hello from kts")""")

        assertEquals("hello from kts", result.stdout.trim())
        assertEquals("", result.stderr.trim())
        assertTrue(result.errors.isEmpty())
    }

    fun `runtime exception is returned as diagnostic`() {
        val result = session.executeScript("throw IllegalStateException(\"boom\")")

        assertTrue(result.errors.any { "boom" in it.message }, "expected a diagnostic describing the failure")
    }

    fun `compile error is returned as diagnostic`() {
        val result = session.executeScript("""val x: Int = "not an int"""")

        assertTrue(result.errors.any { "type mismatch" in it.message.lowercase() }, "expected a type mismatch diagnostic")
    }
}

fun main() {
    val test = KtsSessionTest()
    val cases = listOf(
        "script with println returns its output" to { test.`script with println returns its output`() },
        "runtime exception is returned as diagnostic" to { test.`runtime exception is returned as diagnostic`() },
        "compile error is returned as diagnostic" to { test.`compile error is returned as diagnostic`() },
    )
    var failed = 0
    for ((name, run) in cases) {
        try {
            run()
            println("PASS  $name")
        } catch (e: Throwable) {
            failed++
            println("FAIL  $name :: ${e::class.simpleName}: ${e.message}")
        }
    }
    if (failed > 0) {
        println("$failed test(s) failed")
        kotlin.system.exitProcess(1)
    }
}
