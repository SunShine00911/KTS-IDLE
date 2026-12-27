package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.RunStreams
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
    var checks = mutableListOf<Pair<String, String?>>()
    var checkResult: List<ScriptDiagnostic> = emptyList()
    /** v6-02: what the fake namespace answers, and what was asked for. */
    var completionNames: List<String> = emptyList()
    val completions = mutableListOf<String>()
    var callTipAnswer: String? = null
    val callTipRequests = mutableListOf<String>()
    var lastPath: String? = null
    var lastArgs: List<String> = emptyList()
    var lastStdin: String = ""
    /** ADR-0072: the directory each Run and each warm-up carried; null means "the core derives it". */
    var lastWorkingDirectory: String? = null
    var preparedWorkingDirectory: String? = null
    var prepared: Pair<String, List<String>>? = null
    /** Failure injection for the background paths (ADR-0068); null means succeed. */
    var prepareFailure: Exception? = null
    var completeFailure: Exception? = null
    var callTipFailure: Exception? = null
    /** Lets a run fail after its [interact] hook, so a Stop can race a real execution failure. */
    var executeFailure: Exception? = null
    var resets = 0
    var stops = 0
    var currentState: SessionState = SessionState.Ready

    /**
     * Lets a test make the run talk to the window while it is still running — the shape a
     * script's `readLine()` has (ADR-0046 §5). A real run blocks here; the fake only does so
     * when the test asks it to.
     */
    var interact: ((RunStreams) -> Unit)? = null
    private val listeners = mutableListOf<(SessionEvent) -> Unit>()

    override val state: SessionState get() = currentState

    override fun executeScript(
        source: String,
        path: String?,
        args: List<String>,
        stdin: String,
        streams: RunStreams,
        workingDirectory: String?
    ): ExecutionResult {
        scripts += source
        lastPath = path
        lastArgs = args
        lastStdin = stdin
        lastWorkingDirectory = workingDirectory
        interact?.invoke(streams)
        executeFailure?.let { throw it }
        return scriptResult
    }

    override fun check(source: String, path: String?): List<ScriptDiagnostic> {
        checks += source to path
        return checkResult
    }

    override fun complete(qualifier: String): List<String> {
        completions += qualifier
        completeFailure?.let { throw it }
        return completionNames
    }

    override fun callTip(callee: String): String? {
        callTipRequests += callee
        callTipFailure?.let { throw it }
        return callTipAnswer
    }

    override fun prepare(path: String, args: List<String>, workingDirectory: String?) {
        prepareFailure?.let { throw it }
        prepared = path to args
        preparedWorkingDirectory = workingDirectory
    }

    override fun evaluate(
        expression: String,
        stdin: String,
        streams: RunStreams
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
