package ktsidle.core

import ktsidle.core.i18n.CoreText

import org.jetbrains.kotlin.cli.common.repl.IReplStageState
import org.jetbrains.kotlin.cli.common.repl.ReplCodeLine
import org.jetbrains.kotlin.cli.common.repl.ReplCompileResult
import org.jetbrains.kotlin.cli.common.repl.ReplEvalResult
import org.jetbrains.kotlin.cli.common.repl.ScriptArgsWithTypes
import org.jetbrains.kotlin.mainKts.MainKtsScript
import java.io.File
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.reflect.KClass
import ktsidle.core.protocol.OutputChannel
import kotlin.script.experimental.api.ScriptEvaluationConfiguration
import kotlin.script.experimental.api.constructorArgs
import kotlin.script.experimental.jvm.BasicJvmScriptEvaluator
import kotlin.script.experimental.jvmhost.createJvmCompilationConfigurationFromTemplate
import kotlin.script.experimental.jvmhost.repl.JvmReplCompiler
import kotlin.script.experimental.jvmhost.repl.JvmReplEvaluator

/**
 * Public seam for scripts, REPL evaluation and session reset. UI code never touches compiler classes.
 *
 * [stop] and [restart] exist because the execution core can hang (ADR-0023). Neither may block
 * the caller for longer than it takes to kill a process: the replacement is started off-thread
 * and reported through [addListener], so the window stays usable while the compiler warms up.
 */
interface KtsSession {
    /**
     * Runs [source] as a script. [path] is the document it came from, when it has one: it is
     * carried on every diagnostic so the UI can jump back to the place that failed (ticket 04),
     * and it becomes `__FILE__` (ADR-0024). A run without a path is refused: the core will not
     * invent a file name for an unsaved document.
     *
     * [args] becomes `args` inside the script. Changing either the path or the arguments
     * replaces the run context, which **discards the session** — the JVM cannot rewrite a
     * final script member (ADR-0024).
     *
     * [stdin] is what the script reads from `System.in` for this run only (ADR-0037). Empty
     * means the stream ends immediately: `readlnOrNull()` answers null and `readln()` fails,
     * instead of waiting on a pipe nobody will ever write or close. Changing it never rebuilds
     * the session — input is per run, not part of the run context.
     *
     * [streams] is how the run talks to the window while it is going (ADR-0046): where the
     * output goes, and where a blocked `readLine()` gets its answer. With no output sink the
     * returned [ExecutionResult] carries the whole text, which is what callers that only
     * want an answer — the contract tests, the warm-up — rely on. With one, the result
     * carries empty strings: the sink already has the bytes, and handing them over twice
     * would let the two copies disagree.
     *
     * With no input source, a read past [stdin] answers end-of-stream instead of waiting —
     * the batch behaviour of v0.1. The window always supplies one, so pressing F5 on a
     * script that reads now waits for the user rather than failing (ADR-0046 §5).
     *
     * [workingDirectory] is where the execution process is spawned (ADR-0072): `null`
     * means the document's own folder, an explicit value overrides it. It belongs to the
     * run context like the path and arguments — a different directory replaces the session.
     * The in-process implementation cannot change the JVM's working directory and only
     * carries the value for context comparison; callers that need real cwd need a process.
     */
    fun executeScript(
        source: String,
        path: String? = null,
        args: List<String> = emptyList(),
        stdin: String = "",
        streams: RunStreams = RunStreams(),
        workingDirectory: String? = null
    ): ExecutionResult

    /** Evaluates a shell fragment. Fragments are not documents, so they carry no path. */
    fun evaluate(expression: String, stdin: String = "", streams: RunStreams = RunStreams()): ExecutionResult

    /**
     * Candidate names for [qualifier], read from the live session's namespace (ADR-0050).
     *
     * [qualifier] is an identifier chain up to but not including the dot the user just typed
     * — `""` for the session's own declarations, `p`, `p.x`, `greeting`. It is never
     * evaluated: a call-style qualifier (`bump()`) answers nothing, because executing user
     * code to fill a popup is the trap ADR-0050 closes.
     *
     * The default answers empty so a test double or the in-process session need not
     * implement completion; `DefaultKtsSession` and `ProcessSession` do.
     */
    fun complete(qualifier: String): List<String> = emptyList()

    /**
     * One formatted signature for [callee] (`greet`, `p.greet`), or null when the target is
     * not callable (ADR-0050). Formatting happens in the core because only there are the
     * Kotlin parameter names available; the window paints the string as-is.
     */
    fun callTip(callee: String): String? = null

    /**
     * Compiles [source] as the document at [path] and returns what the compiler complained
     * about — **without running a single line of it** (ticket 13). An empty list means the
     * document compiles.
     *
     * Two things this deliberately is not: it is not a run (no side effects, no `stdout`),
     * and it is not a reset. The session's variables, `__FILE__` and `args` all survive a
     * Check untouched, because the document was compiled, not executed. [path] is used for
     * nothing but naming the file in a diagnostic: unlike [executeScript] it does not build
     * a run context, so a Check can never cause the context switch that discards a session.
     */
    fun check(source: String, path: String?): List<ScriptDiagnostic>

    /**
     * Warms the execution process for [path] / [args] without running anything, so the first
     * Run does not pay the compiler warm-up. Safe to call repeatedly; the in-process
     * implementation has nothing to warm and does nothing.
     *
     * **A warm-up never resets the session** (ADR-0026). It fills an idle session and stops
     * there: if a process is already serving another document, it is left alone, and the
     * context moves only when a Run asks for a different one. That is what lets the window
     * warm up on open and on save without costing the user their variables.
     *
     * [workingDirectory] follows the same rule as in [executeScript] (ADR-0072): `null`
     * means the document's folder, an explicit value overrides it.
     */
    fun prepare(path: String, args: List<String> = emptyList(), workingDirectory: String? = null)

    fun reset()

    /** Current lifecycle state; the window renders it, it never polls. */
    val state: SessionState

    /**
     * Kill the execution process and start a fresh one. **Session variables are lost** —
     * the JVM has no way to interrupt a thread without killing its process (ADR-0023).
     */
    fun stop()

    /** Replace the execution engine, keeping the same contract as [stop]. */
    fun restart()

    /** Registers an observer for state changes and notices. Close the handle to unregister. */
    fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable
}

data class ExecutionResult(
    val stdout: String,
    val stderr: String,
    val errors: List<ScriptDiagnostic> = emptyList(),
    /** Rendered text, not a live object: the value may cross a process boundary (ADR-0023). */
    val value: String? = null,
    val valueType: String? = null,
    /** True when the input is a prefix of something compilable; the Shell uses it for continuation. */
    val incomplete: Boolean = false
)

/**
 * 有状态的交互会话（ADR-0005）：脚本执行与表达式求值共用一份编译/求值历史，
 * 前一段声明的变量在下一段可见；Reset 只替换内存中的会话引擎，磁盘依赖缓存不动。
 *
 * v1 约定单会话单窗口（ADR-0003）；stdout/stderr 是 JVM 全局资源，
 * 多会话并发调用需先扩展输出捕获方式。
 */
/**
 * [standardInput] is where a run's `System.in` comes from (ADR-0037, ADR-0046 §5). The
 * default reads only the text the run was given — the in-process behaviour, unchanged. The
 * execution process passes a source that asks the window once the text runs out.
 */
class DefaultKtsSession(
    initialContext: RunContext? = null,
    private val standardInput: StdinSource = TextStdin
) : KtsSession {

    private val lock = ReentrantReadWriteLock()
    private var engine = newEngine(initialContext)
    private var nextLineNo = 0

    /** What the current engine is bound to; null until the first document run. */
    private var currentContext: RunContext? = initialContext

    private class ReplEngine(
        val compiler: JvmReplCompiler,
        val evaluator: JvmReplEvaluator,
        val compilerState: IReplStageState<*>,
        val evaluatorState: IReplStageState<*>
    )

    /**
     * Where the source came from, and therefore what a position inside it means.
     *
     * A shell fragment is not a document: its line 1 is the fragment's first line, not the
     * editor's, so keeping positions would make the console offer a jump to a random place.
     * Dropping them here beats teaching every renderer which diagnostics are jumptable.
     */
    private enum class Scope {
        Document,
        Shell;

        fun mapPosition(line: Int?, injectedLines: Int): Int? =
            if (this == Document) line?.minus(injectedLines)?.coerceAtLeast(1) else null

        fun keepPosition(column: Int?): Int? = if (this == Document) column else null

        fun keepFrames(frames: List<ScriptFrame>): List<ScriptFrame> = if (this == Document) frames else emptyList()
    }

    private fun newEngine(context: RunContext?): ReplEngine {
        val configuration = createJvmCompilationConfigurationFromTemplate<MainKtsScript>()
        val compiler = JvmReplCompiler(configuration)
        val evaluator = JvmReplEvaluator(
            ScriptEvaluationConfiguration {
                // The script class is (args, scriptFile); the REPL appends previous snippets
                // itself, so these two stay exactly as given (ADR-0024). `args` is one
                // constructor argument, never spread: spreading turns it into N parameters.
                constructorArgs(
                    context?.args?.toTypedArray() ?: emptyArray<String>(),
                    context?.path?.toFile() ?: File(PLACEHOLDER_FILE)
                )
            },
            BasicJvmScriptEvaluator()
        )
        return ReplEngine(compiler, evaluator, compiler.createState(lock), evaluator.createState(lock))
    }

    override fun executeScript(
        source: String,
        path: String?,
        args: List<String>,
        stdin: String,
        streams: RunStreams,
        workingDirectory: String?
    ): ExecutionResult {
        val requested = RunContext.of(path ?: throw MissingRunContextException(), args, workingDirectory)
        return withContext(requested) { runSnippet(source, path, Scope.Document, stdin, streams) }
    }

    override fun evaluate(expression: String, stdin: String, streams: RunStreams): ExecutionResult =
        runSnippet(expression, null, Scope.Shell, stdin, streams)

    /**
     * Reflection over the live history, no compile and no evaluation (ADR-0050).
     *
     * Synchronized on the same monitor as a snippet: the history is the session's state, and
     * reading it while a line is being appended would see a half-built chain. In the
     * execution process requests are serial anyway; this is for the in-process double.
     */
    @Synchronized
    override fun complete(qualifier: String): List<String> =
        ScriptNamespace.complete(scriptInstances(), qualifier)

    @Synchronized
    override fun callTip(callee: String): String? =
        ScriptNamespace.callTip(scriptInstances(), callee)

    private fun scriptInstances(): List<Any> = ScriptNamespace.instances(engine.evaluatorState)

    /**
     * Compiles only: [JvmReplCompiler.compile] is already a separate step from
     * [JvmReplEvaluator.eval], so "check without running" is not a trick here — it is simply
     * not calling the second half.
     *
     * The compile runs against a **throwaway** compiler state. The session's state is the
     * REPL history: a line compiled into it becomes part of what later requests see. If a
     * checked document were appended there, the next Run would meet a stale copy of the same
     * declarations, so Check would have silently changed what Run means. The price is that a
     * document referring to a REPL variable is reported as unresolved — which is the honest
     * answer: the document is checked as the script it would be on its own, not as a
     * continuation of somebody's scratch session.
     */
    @Synchronized
    override fun check(source: String, path: String?): List<ScriptDiagnostic> {
        val (preparedSource, injectedLines) = withDefaultRepository(source)
        val invalidCoordinates = malformedCoordinates(preparedSource, injectedLines, path)
        if (invalidCoordinates.isNotEmpty()) return invalidCoordinates

        val compiler = engine.compiler
        val isolated = compiler.createState(lock)
        return try {
            when (val compiled = compiler.compile(isolated, ReplCodeLine(0, 0, preparedSource))) {
                is ReplCompileResult.Error ->
                    parseDiagnostics(compiled.message, injectedLines, path, Scope.Document)
                // An unfinished document is a broken document once it is a file on disk:
                // there is no "next line" coming, so this must read as a failure.
                is ReplCompileResult.Incomplete -> listOf(ScriptDiagnostic(compiled.message.stripped().second))
                else -> emptyList()
            }
        } finally {
            isolated.dispose()
        }
    }

    /** Nothing to warm: the compiler is already in this process. The directory is only compared. */
    override fun prepare(path: String, args: List<String>, workingDirectory: String?) = Unit

    /**
     * A different document or a different argument list means a new engine, because
     * `__FILE__` and `args` are final script members fixed at construction (ADR-0024).
     * The in-process implementation pays for this by rebuilding; the execution process
     * pays for it by respawning.
     */
    @Synchronized
    private fun <T> withContext(requested: RunContext, body: () -> T): T {
        val current = currentContext
        if (current == null || !current.sameAs(requested)) {
            engine.compilerState.dispose()
            engine.evaluatorState.dispose()
            engine = newEngine(requested)
            nextLineNo = 0
            currentContext = requested
        }
        return body()
    }

    /**
     * In-process there is no separate process to kill, so the honest answer is "cannot":
     * a `while (true) {}` holds this object's monitor and any [stop] would simply queue
     * behind it. The execution process is the only implementation that can honour this
     * (ADR-0023), and it is the only one the window is ever given.
     */
    override val state: SessionState = SessionState.Ready

    override fun stop(): Nothing = throw UnsupportedOperationException(
        CoreText["core.inProcess.noStop"]
    )

    override fun restart(): Nothing = throw UnsupportedOperationException(
        CoreText["core.inProcess.noRestart"]
    )

    override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable = AutoCloseable { }

    @Synchronized
    override fun reset() {
        engine.compilerState.dispose()
        engine.evaluatorState.dispose()
        // Reset clears variables, not the run context: the next Run still belongs to the
        // same document, and `__FILE__` must not silently fall back to the placeholder.
        engine = newEngine(currentContext)
        nextLineNo = 0
    }

    @Synchronized
    private fun runSnippet(
        source: String,
        path: String?,
        scope: Scope,
        stdin: String,
        streams: RunStreams
    ): ExecutionResult {
        val (preparedSource, injectedLines) = withDefaultRepository(source)
        val invalidCoordinates = malformedCoordinates(preparedSource, injectedLines, path)
        if (invalidCoordinates.isNotEmpty()) {
            return ExecutionResult(stdout = "", stderr = "", errors = invalidCoordinates)
        }
        val capture = RunOutput(streams.output)
        // ADR-0037: the stream is per request, so it is installed here and put back below.
        // Empty text is still an **empty stream** in process: a read on a pipe nobody writes
        // to waits forever, and that is the bug v0.1 replaced.
        val originalIn = System.`in`
        System.setIn(standardInput.open(stdin) { capture.flush() })
        try {
            return evaluateIn(preparedSource, injectedLines, path, scope, capture)
        } finally {
            System.setIn(originalIn)
            // The tail of the last line goes out before the result does: a chunk that
            // arrived after the response would belong to no request (ADR-0046).
            capture.finish()
        }
    }

    /** Compiles and evaluates, then turns both streams into the result. */
    private fun evaluateIn(
        preparedSource: String,
        injectedLines: Int,
        path: String?,
        scope: Scope,
        capture: RunOutput
    ): ExecutionResult {
        val (compiled, evaluated) = compileAndEvaluate(preparedSource, nextLineNo++, capture)

        val errors = when (compiled) {
            is ReplCompileResult.Error -> parseDiagnostics(compiled.message, injectedLines, path, scope).toMutableList()
            is ReplCompileResult.Incomplete -> mutableListOf(ScriptDiagnostic(compiled.message.stripped().second))
            else -> mutableListOf()
        }
        var incomplete = compiled is ReplCompileResult.Incomplete
        var value: String? = null
        var valueType: String? = null
        when (evaluated) {
            is ReplEvalResult.ValueResult -> {
                value = evaluated.value?.toString()
                valueType = evaluated.type
            }
            // The evaluator hands over the original throwable; the message alone cannot say
            // what was thrown or where (ticket 04).
            is ReplEvalResult.Error.Runtime -> errors += runtimeDiagnostic(evaluated, injectedLines, path, scope)
            is ReplEvalResult.Error -> errors += parseDiagnostics(evaluated.message, injectedLines, path, scope)
            is ReplEvalResult.HistoryMismatch -> errors += ScriptDiagnostic(CoreText["core.session.historyMismatch"])
            is ReplEvalResult.Incomplete -> {
                incomplete = true
                errors += ScriptDiagnostic(CoreText["core.session.incompleteInput"])
            }
            else -> Unit
        }

        return ExecutionResult(
            stdout = capture.text(OutputChannel.Stdout),
            stderr = capture.text(OutputChannel.Stderr),
            errors = errors,
            value = value,
            valueType = valueType,
            incomplete = incomplete
        )
    }

    /**
     * Compiles and evaluates one line with the process streams redirected into [capture].
     *
     * The REPL engine writes every `println` straight to `System.out`, so swapping the streams
     * around the call is the only way to capture what a snippet prints. That is a side effect on
     * the whole process, which is why it lives in one function whose `finally` always restores
     * them — inside [runSnippet] it was easy to read past the restore and think it optional.
     */
    private fun compileAndEvaluate(
        source: String,
        lineNo: Int,
        capture: RunOutput
    ): Pair<ReplCompileResult, ReplEvalResult?> {
        // Kotlin 2.4's REPL evaluator injects previous snippets itself; passing explicit
        // constructor args here would duplicate them ("wrong number of arguments: 5 expected: 3").
        val scriptArgs = ScriptArgsWithTypes(emptyArray(), emptyArray<KClass<out Any>>())
        val currentEngine = engine
        val originalOut = System.out
        val originalErr = System.err
        try {
            System.setOut(capture.out())
            System.setErr(capture.err())
            val compiled = currentEngine.compiler.compile(
                currentEngine.compilerState,
                ReplCodeLine(lineNo, 0, source)
            )
            val evaluated = if (compiled is ReplCompileResult.CompiledClasses) {
                currentEngine.evaluator.eval(currentEngine.evaluatorState, compiled, scriptArgs, null)
            } else null
            return compiled to evaluated
        } finally {
            System.setOut(originalOut)
            System.setErr(originalErr)
        }
    }

    companion object {
        private const val PLACEHOLDER_FILE = "session.kts"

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
        private fun malformedCoordinates(source: String, injectedLines: Int, path: String?): List<ScriptDiagnostic> {
            val diagnostics = mutableListOf<ScriptDiagnostic>()
            for ((index, line) in source.lineSequence().withIndex()) {
                val trimmed = line.trimStart()
                if (!isHeaderLine(trimmed)) break
                val invalid = invalidCoordinate(trimmed, path, index + 1 - injectedLines)
                if (invalid != null) diagnostics += invalid
            }
            return diagnostics
        }

        /** Header lines of a file annotation are blank, comments, `package`, `import` or `@file:`. */
        private fun isHeaderLine(trimmed: String): Boolean =
            trimmed.isBlank() ||
                trimmed.startsWith("//") ||
                trimmed.startsWith("/*") ||
                trimmed.startsWith("*") ||
                trimmed.startsWith("package ") ||
                trimmed.startsWith("import ") ||
                trimmed.startsWith("@file:")

        /** The diagnostic for one bad `@file:DependsOn` line, or null when it is fine. */
        private fun invalidCoordinate(trimmed: String, path: String?, line: Int): ScriptDiagnostic? {
            val coordinate = DEPENDS_ON.find(trimmed)?.groupValues?.get(1) ?: return null
            if (MavenCoordinate.parse(coordinate) != null) return null
            return ScriptDiagnostic(
                message = CoreText.format("core.depends.invalidCoordinate", coordinate),
                path = path,
                line = line.coerceAtLeast(1)
            )
        }

        /** Split a REPL error message into diagnostics with source-mapped positions. */
        private fun parseDiagnostics(
            message: String,
            injectedLines: Int,
            path: String?,
            scope: Scope
        ): List<ScriptDiagnostic> {
            val matches = REPL_LOCATION.findAll(message).toList()
            if (matches.isEmpty()) {
                val (severity, text) = clarify(message.trim()).stripped()
                return listOf(ScriptDiagnostic(text, severity))
            }
            return matches.map { match ->
                val (severity, text) = clarify(match.groupValues[1].trim()).stripped()
                ScriptDiagnostic(
                    message = text,
                    severity = severity,
                    path = path,
                    // A shell fragment's line numbers describe the fragment, not the editor:
                    // keeping them would make the console offer a jump to a random line.
                    line = scope.mapPosition(match.groupValues[2].toIntOrNull(), injectedLines),
                    column = scope.keepPosition(match.groupValues[3].toIntOrNull())
                )
            }
        }

        /**
         * First line `Type: message` built from the throwable itself, frames underneath.
         * A null message (an NPE, for instance) yields the bare type name — never `null`.
         */
        private fun runtimeDiagnostic(
            error: ReplEvalResult.Error.Runtime,
            injectedLines: Int,
            path: String?,
            scope: Scope
        ): ScriptDiagnostic {
            val cause = error.cause ?: return ScriptDiagnostic(error.message, path = path)
            val type = cause.javaClass.simpleName.ifBlank { cause.javaClass.name }
            val message = cause.message?.takeIf { it.isNotBlank() }?.let { "$type: $it" } ?: type
            return ScriptDiagnostic(
                message = message,
                path = path,
                frames = scope.keepFrames(StackFrames.of(cause, injectedLines))
            )
        }

        /**
         * The compiler prefixes each message with its severity word; the field carries that
         * information now, so every entry point removes the word here rather than in the UI
         * (ADR-0011).
         */
        private fun String.stripped(): Pair<DiagnosticSeverity, String> = when {
            startsWith("ERROR ") -> DiagnosticSeverity.Error to removePrefix("ERROR ")
            startsWith("WARNING ") -> DiagnosticSeverity.Warning to removePrefix("WARNING ")
            startsWith("INFO ") -> DiagnosticSeverity.Info to removePrefix("INFO ")
            else -> DiagnosticSeverity.Error to this
        }

        /**
         * Turn the compiler's "File '<coordinate>' not found" warning into an actionable
         * resolution failure. Other missing-file diagnostics are left untouched.
         */
        private fun clarify(message: String): String {
            val coordinate = UNRESOLVED_FILE.find(message)?.groupValues?.get(1) ?: return message
            if (MavenCoordinate.parse(coordinate) == null) return message
            return CoreText.format("core.depends.resolveFailed", coordinate)
        }

        /**
         * Ensure `@file:DependsOn` resolves from the mirror first and falls back to Maven
         * Central when it does not (ADR-0074). A script that declares its own repository is
         * left untouched. Returns the source to compile and the number of lines prepended,
         * so diagnostics can be mapped back to user lines.
         */
        internal fun withDefaultRepository(source: String): Pair<String, Int> {
            val declaresRepository = source.lineSequence().any {
                it.trimStart().startsWith("@file:Repository")
            }
            if (declaresRepository) return source to 0
            return "$DEFAULT_REPOSITORY_ANNOTATIONS\n$source" to 2
        }
    }
}

/** Maven mirror tried first for all script dependency resolution; see ADR-0014, ADR-0074. */
const val DEFAULT_REPOSITORY_URL = "https://maven.aliyun.com/repository/public/"

/** Fallback repository when the mirror does not serve an artifact; see ADR-0074. */
const val FALLBACK_REPOSITORY_URL = "https://repo1.maven.org/maven2/"

private const val DEFAULT_REPOSITORY_ANNOTATIONS =
    "@file:Repository(\"$DEFAULT_REPOSITORY_URL\")\n" +
        "@file:Repository(\"$FALLBACK_REPOSITORY_URL\")"
