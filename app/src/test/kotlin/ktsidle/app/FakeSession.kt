package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession

/** Records what the UI asked for; the real execution core is exercised in `:core`. */
internal class FakeSession(
    private val scriptResult: ExecutionResult = ExecutionResult("", ""),
    private val evaluation: (String) -> ExecutionResult = { scriptResult }
) : KtsSession {

    val scripts = mutableListOf<String>()
    val expressions = mutableListOf<String>()
    var resets = 0

    override fun executeScript(source: String): ExecutionResult {
        scripts += source
        return scriptResult
    }

    override fun evaluate(expression: String): ExecutionResult {
        expressions += expression
        return evaluation(expression)
    }

    override fun reset() {
        resets++
    }
}
