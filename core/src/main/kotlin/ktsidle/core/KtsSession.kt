package ktsidle.core

import org.jetbrains.kotlin.cli.common.repl.IReplStageState
import org.jetbrains.kotlin.cli.common.repl.ReplCodeLine
import org.jetbrains.kotlin.cli.common.repl.ReplCompileResult
import org.jetbrains.kotlin.cli.common.repl.ReplEvalResult
import org.jetbrains.kotlin.cli.common.repl.ScriptArgsWithTypes
import org.jetbrains.kotlin.mainKts.MainKtsScript
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.reflect.KClass
import kotlin.script.experimental.api.ScriptEvaluationConfiguration
import kotlin.script.experimental.api.constructorArgs
import kotlin.script.experimental.jvm.BasicJvmScriptEvaluator
import kotlin.script.experimental.jvmhost.createJvmCompilationConfigurationFromTemplate
import kotlin.script.experimental.jvmhost.repl.JvmReplCompiler
import kotlin.script.experimental.jvmhost.repl.JvmReplEvaluator

/** Public seam for scripts, REPL evaluation and session reset. UI code never touches compiler classes. */
interface KtsSession {
    fun executeScript(source: String): ExecutionResult
    fun evaluate(expression: String): ExecutionResult
    fun reset()
}

data class ScriptDiagnostic(val message: String, val line: Int? = null, val column: Int? = null)

data class ExecutionResult(
    val stdout: String,
    val stderr: String,
    val errors: List<ScriptDiagnostic> = emptyList(),
    val value: Any? = null,
    val valueType: String? = null
)

/**
 * 有状态的交互会话（ADR-0005）：脚本执行与表达式求值共用一份编译/求值历史，
 * 前一段声明的变量在下一段可见；Reset 只替换内存中的会话引擎，磁盘依赖缓存不动。
 *
 * v1 约定单会话单窗口（ADR-0003）；stdout/stderr 是 JVM 全局资源，
 * 多会话并发调用需先扩展输出捕获方式。
 */
class DefaultKtsSession : KtsSession {

    private val lock = ReentrantReadWriteLock()
    private var engine = newEngine()
    private var nextLineNo = 0

    private class ReplEngine(
        val compiler: JvmReplCompiler,
        val evaluator: JvmReplEvaluator,
        val compilerState: IReplStageState<*>,
        val evaluatorState: IReplStageState<*>
    )

    private fun newEngine(): ReplEngine {
        val configuration = createJvmCompilationConfigurationFromTemplate<MainKtsScript>()
        val compiler = JvmReplCompiler(configuration)
        val evaluator = JvmReplEvaluator(
            ScriptEvaluationConfiguration {
                // MainKtsScript's constructor is (args, scriptFile); the REPL adds
                // previous snippets itself, and empty scriptArgs leaves these intact.
                constructorArgs(emptyArray<String>(), File("session.kts"))
            },
            BasicJvmScriptEvaluator()
        )
        return ReplEngine(compiler, evaluator, compiler.createState(lock), evaluator.createState(lock))
    }

    override fun executeScript(source: String): ExecutionResult = runSnippet(source)

    override fun evaluate(expression: String): ExecutionResult = runSnippet(expression)

    @Synchronized
    override fun reset() {
        engine.compilerState.dispose()
        engine.evaluatorState.dispose()
        engine = newEngine()
        nextLineNo = 0
    }

    @Synchronized
    private fun runSnippet(source: String): ExecutionResult {
        val (preparedSource, injectedLines) = withDefaultRepository(source)
        val invalidCoordinates = malformedCoordinates(preparedSource, injectedLines)
        if (invalidCoordinates.isNotEmpty()) {
            return ExecutionResult(stdout = "", stderr = "", errors = invalidCoordinates)
        }
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val originalOut = System.out
        val originalErr = System.err
        val currentEngine = engine
        val lineNo = nextLineNo++

        // Kotlin 2.4's REPL evaluator injects previous snippets itself; passing explicit
        // constructor args here would duplicate them ("wrong number of arguments: 5 expected: 3").
        val scriptArgs = ScriptArgsWithTypes(emptyArray(), emptyArray<KClass<out Any>>())

        val compiled: ReplCompileResult
        val evaluated: ReplEvalResult?
        try {
            System.setOut(PrintStream(out, true, UTF_8))
            System.setErr(PrintStream(err, true, UTF_8))
            compiled = currentEngine.compiler.compile(
                currentEngine.compilerState,
                ReplCodeLine(lineNo, 0, preparedSource)
            )
            evaluated = if (compiled is ReplCompileResult.CompiledClasses) {
                currentEngine.evaluator.eval(currentEngine.evaluatorState, compiled, scriptArgs, null)
            } else null
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
        }

        val errors = when (compiled) {
            is ReplCompileResult.Error -> parseDiagnostics(compiled.message, injectedLines).toMutableList()
            is ReplCompileResult.Incomplete -> mutableListOf(ScriptDiagnostic(compiled.message.stripSeverity()))
            else -> mutableListOf()
        }
        var value: Any? = null
        var valueType: String? = null
        when (evaluated) {
            is ReplEvalResult.ValueResult -> {
                value = evaluated.value
                valueType = evaluated.type
            }
            is ReplEvalResult.Error -> errors += parseDiagnostics(evaluated.message, injectedLines)
            is ReplEvalResult.HistoryMismatch -> errors += ScriptDiagnostic("会话历史不匹配")
            is ReplEvalResult.Incomplete -> errors += ScriptDiagnostic("会话输入不完整")
            else -> Unit
        }

        return ExecutionResult(
            stdout = out.toString(UTF_8),
            stderr = err.toString(UTF_8),
            errors = errors,
            value = value,
            valueType = valueType
        )
    }

    companion object {
        private val UTF_8 = StandardCharsets.UTF_8.name()

        // Kotlin 2.4's REPL reports locations as message suffixes such as
        // "(Line_0.main.kts:2:14)" rather than a structured CompilerMessageLocation.
        private val REPL_LOCATION = Regex("(.*?)\\((?:Line_\\d+\\.)?[^:()]*\\.kts:(\\d+):(\\d+)\\)")

        private val DEPENDS_ON = Regex("@file:DependsOn\\s*\\(\\s*\"([^\"]+)\"")
        private val UNRESOLVED_FILE = Regex("^WARNING File '([^']+)' not found$")

        /**
         * Reject malformed coordinates in file annotations before compiling the snippet.
         * Only the file header is scanned: later `@file:` text is either a string literal
         * or ordinary code, not an annotation.
         */
        private fun malformedCoordinates(source: String, injectedLines: Int): List<ScriptDiagnostic> {
            val diagnostics = mutableListOf<ScriptDiagnostic>()
            for ((index, line) in source.lineSequence().withIndex()) {
                val trimmed = line.trimStart()
                val isHeaderLine = trimmed.isBlank() ||
                    trimmed.startsWith("//") || trimmed.startsWith("/*") || trimmed.startsWith("*") ||
                    trimmed.startsWith("package ") || trimmed.startsWith("import ") || trimmed.startsWith("@file:")
                if (!isHeaderLine) break
                if (!trimmed.startsWith("@file:DependsOn")) continue
                val coordinate = DEPENDS_ON.find(trimmed)?.groupValues?.get(1) ?: continue
                if (MavenCoordinate.parse(coordinate) != null) continue
                diagnostics += ScriptDiagnostic(
                    message = "依赖坐标格式无效：'$coordinate'，应为 group:artifact:version",
                    line = (index + 1 - injectedLines).coerceAtLeast(1)
                )
            }
            return diagnostics
        }

        /** Split a REPL error message into diagnostics with source-mapped positions. */
        private fun parseDiagnostics(message: String, injectedLines: Int): List<ScriptDiagnostic> {
            val matches = REPL_LOCATION.findAll(message).toList()
            if (matches.isEmpty()) return listOf(ScriptDiagnostic(clarify(message.trim()).stripSeverity()))
            return matches.map { match ->
                ScriptDiagnostic(
                    message = clarify(match.groupValues[1].trim()).stripSeverity(),
                    line = match.groupValues[2].toIntOrNull()?.minus(injectedLines)?.coerceAtLeast(1),
                    column = match.groupValues[3].toIntOrNull()
                )
            }
        }

        /**
         * Turn the compiler's "File '<coordinate>' not found" warning into an actionable
         * resolution failure. Other missing-file diagnostics are left untouched.
         */
        /**
         * The compiler prefixes each message with its severity word; callers already colour
         * diagnostics, so every entry point drops it here rather than in the UI (ADR-0011).
         */
        private fun String.stripSeverity(): String = removePrefix("ERROR ").removePrefix("WARNING ")

        private fun clarify(message: String): String {
            val coordinate = UNRESOLVED_FILE.find(message)?.groupValues?.get(1) ?: return message
            if (MavenCoordinate.parse(coordinate) == null) return message
            return "依赖解析失败：找不到 '$coordinate'。请检查坐标版本，或确认仓库可访问（离线时需已缓存）。"
        }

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
