package ktsidle.app

import java.nio.file.Files
import ktsidle.core.KtsSession
import ktsidle.core.PathIdentity
import ktsidle.core.ProcessSession
import ktsidle.core.ScriptDiagnostic

/**
 * Bundle self-check (ticket 06). A jlink image only carries the modules jlink was
 * told about, so the failure mode we must catch is "the runtime starts but the script
 * compiler cannot" — which only shows up when a script actually compiles.
 *
 * It runs through the production path ([ProcessSession]), so it also proves the execution
 * process can be spawned from the bundled runtime and spoken to (ADR-0023).
 *
 * Prints one line per checked behaviour and returns a process exit code.
 */
object SelfTest {

    /**
     * Script + expression together cover compile, run, value extraction and session reuse.
     * The last three lines prove ADR-0024 and ADR-0072 end to end: `__FILE__` must be the
     * real document, `args` must arrive as one array (not as N constructor parameters), and
     * the execution process must have been spawned in the document's own folder.
     */
    private const val SCRIPT = """
        val greeting = "kts-idle"
        fun shout(text: String) = text.uppercase()
        println(shout(greeting))
        println(__FILE__)
        println(args.size)
        println(System.getProperty("user.dir"))
        6 * 7
    """

    fun run(session: KtsSession = ProcessSession(), out: (String) -> Unit = ::println): Int {
        // Which implementation this run exercised: the bundle must be using the execution
        // process, otherwise the check proves nothing about what users actually run.
        out("selftest: session=${session::class.simpleName}")

        // ADR-0024: a run needs a real document, so the check writes one first. It also
        // proves `__FILE__` reaches the script through the handshake.
        val scriptFile = Files.createTempFile("ktsidle-selftest", ".kts").toFile()
        scriptFile.writeText(SCRIPT.trimIndent())
        val documentPath = scriptFile.absolutePath
        val script = try {
            session.executeScript(SCRIPT.trimIndent(), documentPath)
        } finally {
            scriptFile.delete()
        }
        if (script.errors.isNotEmpty()) return fail(out, script.errors.map(::describe))

        val lines = script.stdout.trim().lines()
        val workingDirectory = scriptFile.parentFile.absolutePath
        val problems = buildList {
            if (lines.getOrNull(0) != "KTS-IDLE") add("stdout was '${lines.getOrNull(0)}'")
            if (lines.getOrNull(1) != documentPath) {
                add("__FILE__ was '${lines.getOrNull(1)}', expected '$documentPath'")
            }
            if (lines.getOrNull(2) != "0") add("args.size was '${lines.getOrNull(2)}', expected 0")
            val reported = lines.getOrNull(3)
            // ADR-0072: the child reports its resolved cwd, which may differ from the parent's
            // spelling across symlinked temp dirs (e.g. /var → /private/var on macOS).
            if (reported == null || !PathIdentity.same(reported, workingDirectory)) {
                add("child user.dir was '$reported', expected '$workingDirectory'")
            }
            // Values cross the process boundary as text (ADR-0023), so compare strings.
            if (script.value != "42") add("script value was ${script.value} (${script.valueType})")
        }
        if (problems.isNotEmpty()) return fail(out, problems)
        out(
            "selftest: script ran, stdout=${lines[0]}, __FILE__=$documentPath, args=0, " +
                "cwd=$workingDirectory, value=${script.value} (${script.valueType})"
        )

        // Evaluation goes through the session, so this also proves the REPL path works
        // with the same Kotlin compiler inside the image.
        val evaluation = session.evaluate("greeting.length")
        if (evaluation.errors.isNotEmpty()) return fail(out, evaluation.errors.map(::describe))
        if (evaluation.value != "8") {
            return fail(out, listOf("greeting.length was ${evaluation.value} (${evaluation.valueType})"))
        }
        out("selftest: evaluate greeting.length=${evaluation.value} (${evaluation.valueType})")

        // Ticket 04: a failure has to arrive as a type plus frames, not as a bare string.
        // This runs in the shipped runtime, which is the only place where the frame filtering
        // could differ from what the unit tests see.
        val failure = session.executeScript(
            """throw IllegalStateException("selftest-kaboom")""",
            sessionFile()
        )
        val diagnostic = failure.errors.singleOrNull()
            ?: return fail(out, listOf("expected exactly one diagnostic, got ${failure.errors.size}"))
        if (diagnostic.message != "IllegalStateException: selftest-kaboom") {
            return fail(out, listOf("the failure was reported as '${diagnostic.message}'"))
        }
        val userFrame = diagnostic.frames.firstOrNull { it.isUserCode }
            ?: return fail(out, listOf("no user frame in ${diagnostic.frames}"))
        out("selftest: failure reported as '${diagnostic.message}' with a frame at line ${userFrame.line}")

        out("SELFTEST OK")
        return 0
    }

    /** A scratch document for checks that only need a path, not the file's contents. */
    private fun sessionFile(): String {
        val file = Files.createTempFile("ktsidle-selftest-error", ".kts").toFile()
        file.writeText("throw IllegalStateException()")
        file.deleteOnExit()
        return file.absolutePath
    }

    /** ASCII on purpose: this text goes to a cmd console that may use the OEM code page. */
    private fun describe(diagnostic: ScriptDiagnostic): String {
        val where = listOfNotNull(diagnostic.line, diagnostic.column).joinToString(",")
        return if (where.isEmpty()) diagnostic.message else "${diagnostic.message} (at $where)"
    }

    private fun fail(out: (String) -> Unit, problems: List<String>): Int {
        problems.forEach { out("selftest: $it") }
        out("SELFTEST FAILED")
        return 1
    }
}
