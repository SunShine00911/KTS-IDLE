package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.ScriptDiagnostic
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

/** Where results are rendered. The UI supplies a Swing implementation; tests record. */
interface ConsoleSink {
    fun appendOutput(text: String)
    fun appendError(text: String)
    fun appendDiagnostic(text: String)

    /** Echo of what the user typed into the REPL. */
    fun appendInput(text: String)

    /** Non-error status such as the reset marker. */
    fun appendNotice(text: String)

    fun clear()
}

/**
 * The single owner of the interactive session (ADR-0005): script runs, REPL
 * evaluations and resets all go through here, serialized on one background thread
 * (ADR-0018) so the editor and the console can never interleave execution-core work.
 *
 * Callbacks and console writes may arrive on the executor thread; the UI adapts.
 */
class SessionController(
    private val session: KtsSession,
    private val console: ConsoleSink,
    private val executor: Executor,
    private val onRunningChanged: (Boolean) -> Unit = {}
) {

    private val pending = AtomicInteger(0)

    /** True while any submission — running or queued — is still in flight. */
    val isBusy: Boolean get() = pending.get() > 0

    fun runScript(source: String) = submit { session.executeScript(source) }

    fun evaluate(expression: String) = submit { session.evaluate(expression) }

    fun reset() = submit {
        session.reset()
        console.appendNotice("— 会话已重置 —\n")
        null
    }

    fun clearOutput() = console.clear()

    private fun submit(work: () -> ExecutionResult?) {
        // Busy means "queue is not empty", so a queued task does not unlock the UI early.
        if (pending.getAndIncrement() == 0) onRunningChanged(true)
        try {
            executor.execute {
                try {
                    work()?.let(::deliver)
                } catch (exception: Exception) {
                    reportFailure(exception)
                } finally {
                    finished()
                }
            }
        } catch (exception: RuntimeException) {
            // The executor rejected the task (for example during shutdown).
            reportFailure(exception)
            finished()
        }
    }

    private fun finished() {
        if (pending.decrementAndGet() == 0) onRunningChanged(false)
    }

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

    private fun format(diagnostic: ScriptDiagnostic): String {
        val line = diagnostic.line ?: return "错误: ${diagnostic.message}"
        val column = diagnostic.column?.let { ", 列 $it" } ?: ""
        return "行 $line$column: ${diagnostic.message}"
    }

    private fun terminated(text: String) = if (text.endsWith("\n")) text else "$text\n"
}
