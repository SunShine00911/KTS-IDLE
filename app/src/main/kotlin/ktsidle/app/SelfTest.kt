package ktsidle.app

import ktsidle.core.DefaultKtsSession
import ktsidle.core.KtsSession
import ktsidle.core.ScriptDiagnostic

/**
 * Bundle self-check (ticket 06). A jlink image only carries the modules jlink was
 * told about, so the failure mode we must catch is "the runtime starts but the script
 * compiler cannot" — which only shows up when a script actually compiles.
 *
 * Prints one line per checked behaviour and returns a process exit code.
 */
object SelfTest {

    /** Script + expression together cover compile, run, value extraction and session reuse. */
    private const val SCRIPT = """
        val greeting = "kts-idle"
        fun shout(text: String) = text.uppercase()
        println(shout(greeting))
        6 * 7
    """

    fun run(session: KtsSession = DefaultKtsSession(), out: (String) -> Unit = ::println): Int {
        val script = session.executeScript(SCRIPT.trimIndent())
        if (script.errors.isNotEmpty()) return failWithDiagnostics(out, script.errors)

        val problems = buildList {
            if (script.stdout.trim() != "KTS-IDLE") add("stdout was '${script.stdout.trim()}'")
            if (script.value != 42) add("script value was ${script.value} (${script.valueType})")
        }
        if (problems.isNotEmpty()) return fail(out, problems)
        out("selftest: script ran, stdout=${script.stdout.trim()}, value=${script.value} (${script.valueType})")

        // Evaluation goes through the session, so this also proves the REPL path works
        // with the same Kotlin compiler inside the image.
        val evaluation = session.evaluate("greeting.length")
        if (evaluation.errors.isNotEmpty()) return failWithDiagnostics(out, evaluation.errors)
        if (evaluation.value != 8) {
            return fail(out, listOf("greeting.length was ${evaluation.value} (${evaluation.valueType})"))
        }
        out("selftest: evaluate greeting.length=${evaluation.value} (${evaluation.valueType})")

        out("SELFTEST OK")
        return 0
    }

    private fun failWithDiagnostics(out: (String) -> Unit, diagnostics: List<ScriptDiagnostic>): Int =
        fail(out, diagnostics.map { "$it" }.ifEmpty { listOf("no diagnostics reported") })

    private fun fail(out: (String) -> Unit, problems: List<String>): Int {
        problems.forEach { out("selftest: $it") }
        out("SELFTEST FAILED")
        return 1
    }
}
