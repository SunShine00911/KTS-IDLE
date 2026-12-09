package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.OutputSink
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.SessionEvent
import ktsidle.core.SessionState

/** Records what the UI asked for; the real execution core is exercised in `:core`. */
internal class FakeSession(
    private val scriptResult: ExecutionResult = ExecutionResult("", ""),
    private val evaluation: (String) -> ExecutionResult = { scriptResult }
) : KtsSession {

    val scripts = mutableListOf<String>()
    val expressions = mutableListOf<String>()
    /** Every Check request, as (source, path); ticket 13 must never turn one into a run. */
    val checks = mutableListOf<Pair<String, String?>>()
    var checkResult: List<ScriptDiagnostic> = emptyList()
    var lastPath: String? = null
    var lastArgs: List<String> = emptyList()
    var lastStdin: String = ""
    var prepared: Pair<String, List<String>>? = null
    var resets = 0
    var stops = 0
    var currentState: SessionState = SessionState.Ready
    private val listeners = mutableListOf<(SessionEvent) -> Unit>()

    override val state: SessionState get() = currentState

    override fun executeScript(
        source: String,
        path: String?,
        args: List<String>,
        stdin: String,
        output: OutputSink?
    ): ExecutionResult {
        scripts += source
        lastPath = path
        lastArgs = args
        lastStdin = stdin
        return scriptResult
    }

    override fun check(source: String, path: String?): List<ScriptDiagnostic> {
        checks += source to path
        return checkResult
    }

    override fun prepare(path: String, args: List<String>) {
        prepared = path to args
    }

    override fun evaluate(
        expression: String,
        stdin: String,
        output: OutputSink?
    ): ExecutionResult {
        expressions += expression
        return evaluation(expression)
    }

    override fun reset() {
        resets++
    }

    override fun stop() {
        stops++
    }

    override fun restart() {
        stops++
    }

    override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    /** Lets a test push a state change or notice the way the real session would. */
    fun emit(event: SessionEvent) {
        listeners.toList().forEach { it(event) }
    }
}
