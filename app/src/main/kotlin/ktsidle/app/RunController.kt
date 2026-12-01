package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession

/** Where run results are rendered. The UI supplies a Swing implementation; tests record. */
interface ConsoleSink {
    fun appendOutput(text: String)
    fun appendError(text: String)
    fun appendDiagnostic(text: String)
    fun clear()
}

/**
 * Runs the current script through the execution core (ADR-0003: never through the
 * compiler directly) on a background [java.util.concurrent.Executor], so the UI
 * thread stays responsive (ADR-0015).
 *
 * Callbacks and console writes may arrive on the executor thread; the UI adapts.
 */
class RunController(
    private val session: KtsSession,
    private val console: ConsoleSink,
    private val executor: java.util.concurrent.Executor,
    private val onRunningChanged: (Boolean) -> Unit = {}
) {

    fun run(source: String) {
        onRunningChanged(true)
        try {
            executor.execute {
                try {
                    deliver(session.executeScript(source))
                } catch (exception: Exception) {
                    reportFailure(exception)
                } finally {
                    onRunningChanged(false)
                }
            }
        } catch (exception: RuntimeException) {
            // The executor rejected the task (for example during shutdown).
            reportFailure(exception)
            onRunningChanged(false)
        }
    }

    fun clearOutput() = console.clear()

    private fun deliver(result: ExecutionResult) {
        if (result.stdout.isNotEmpty()) console.appendOutput(terminated(result.stdout))
        if (result.stderr.isNotEmpty()) console.appendError(terminated(result.stderr))
        result.errors.forEach { console.appendDiagnostic(format(it) + "\n") }
        if (result.errors.isEmpty() && result.value != null) {
            val type = result.valueType?.let { "  ($it)" } ?: ""
            console.appendOutput("=> ${result.value}$type\n")
        }
    }

    private fun reportFailure(exception: Exception) {
        console.appendDiagnostic("执行失败：${exception.message ?: exception::class.simpleName}\n")
    }

    private fun format(diagnostic: ktsidle.core.ScriptDiagnostic): String {
        val line = diagnostic.line ?: return "错误: ${diagnostic.message}"
        val column = diagnostic.column?.let { ", 列 $it" } ?: ""
        return "行 $line$column: ${diagnostic.message}"
    }

    private fun terminated(text: String) = if (text.endsWith("\n")) text else "$text\n"
}
