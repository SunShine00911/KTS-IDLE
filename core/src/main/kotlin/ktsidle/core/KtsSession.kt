package ktsidle.core

import org.jetbrains.kotlin.mainKts.MainKtsScript
import kotlin.script.experimental.api.ResultValue
import kotlin.script.experimental.api.ResultWithDiagnostics
import kotlin.script.experimental.api.ScriptDiagnostic as KotlinDiagnostic
import kotlin.script.experimental.api.ScriptEvaluationConfiguration
import kotlin.script.experimental.api.constructorArgs
import kotlin.script.experimental.host.StringScriptSource
import kotlin.script.experimental.jvmhost.BasicJvmScriptingHost
import kotlin.script.experimental.jvmhost.createJvmCompilationConfigurationFromTemplate
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets

/** Public seam for executing a script. UI code depends on this, never on compiler classes. */
interface KtsSession {
    fun executeScript(source: String): ExecutionResult
}

data class ScriptDiagnostic(val message: String, val line: Int? = null, val column: Int? = null)

data class ExecutionResult(
    val stdout: String,
    val stderr: String,
    val errors: List<ScriptDiagnostic> = emptyList()
)

/**
 * Executes `.kts` scripts through the Kotlin Scripting API with an embedded compiler.
 * Holds the host and compilation configuration so a session is a stable, reusable object.
 */
class DefaultKtsSession : KtsSession {

    private val host = BasicJvmScriptingHost()
    private val compilationConfiguration = createJvmCompilationConfigurationFromTemplate<MainKtsScript>()

    override fun executeScript(source: String): ExecutionResult {
        val (preparedSource, injectedLines) = withDefaultRepository(source)
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val originalOut = System.out
        val originalErr = System.err

        // Kotlin 2.4's MainKtsScript constructor is (args: Array<String>, scriptFile: File).
        // The File is the location reported by diagnostics; inline sources use a virtual path.
        val sourceName = "script.kts"
        val evaluationConfiguration = ScriptEvaluationConfiguration {
            constructorArgs(emptyArray<String>(), File(sourceName))
        }

        val outcome = try {
            System.setOut(PrintStream(out, true, UTF_8))
            System.setErr(PrintStream(err, true, UTF_8))
            host.eval(StringScriptSource(preparedSource, sourceName, sourceName), compilationConfiguration, evaluationConfiguration)
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
        }

        val errors = outcome.reports
            .filter { it.severity >= KotlinDiagnostic.Severity.ERROR }
            .map { report ->
                val location = report.location?.start
                ScriptDiagnostic(
                    message = report.message,
                    line = location?.line?.minus(injectedLines)?.coerceAtLeast(1),
                    column = location?.col
                )
            }
            .toMutableList()

        when {
            outcome is ResultWithDiagnostics.Failure && errors.isEmpty() ->
                errors += ScriptDiagnostic("Script execution failed")
            outcome is ResultWithDiagnostics.Success &&
                outcome.value.returnValue is ResultValue.Error -> {
                val failure = (outcome.value.returnValue as ResultValue.Error).error
                errors += ScriptDiagnostic("${failure::class.java.simpleName}: ${failure.message.orEmpty()}")
            }
        }

        return ExecutionResult(
            stdout = out.toString(UTF_8),
            stderr = err.toString(UTF_8),
            errors = errors
        )
    }

    companion object {
        private val UTF_8 = StandardCharsets.UTF_8.name()

        /**
         * Ensure `@file:DependsOn` resolves from the configured mirror even when the script
         * does not declare a repository itself (ADR-0014). Returns the source to compile and
         * the number of lines prepended, so diagnostics can be mapped back to user lines.
         */
        private fun withDefaultRepository(source: String): Pair<String, Int> {
            val declaresRepository = source.lineSequence().any {
                it.trimStart().startsWith("@file:Repository")
            }
            if (declaresRepository) return source to 0
            return "$DEFAULT_REPOSITORY_ANNOTATION\n$source" to 1
        }
    }
}

/** Maven mirror used for all script dependency resolution; see ADR-0014. */
const val DEFAULT_REPOSITORY_URL = "https://maven.aliyun.com/repository/public/"

private const val DEFAULT_REPOSITORY_ANNOTATION =
    "@file:Repository(\"$DEFAULT_REPOSITORY_URL\")"
