package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.InputLine
import ktsidle.core.InputSource
import ktsidle.core.OutputSink
import ktsidle.core.RunStreams
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.SessionEvent
import ktsidle.core.SessionReplacedException
import ktsidle.core.SessionState
import ktsidle.core.protocol.OutputChannel
import java.time.Duration
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** Where results are rendered. The UI supplies a Swing implementation; tests record. */
interface ConsoleSink {
    fun appendOutput(text: String)
    fun appendError(text: String)
    fun appendDiagnostic(text: String)

    /** Echo of what the user typed into the REPL. */
    fun appendInput(text: String)

    /** Non-error status such as the reset marker. */
    fun appendNotice(text: String)

    /**
     * Drops the oldest run blocks, keeping the newest [keep] (ticket 06). Sinks that do not
     * model blocks — a plain text recorder, a test double — may ignore it.
     */
    fun trimRuns(keep: Int) = Unit

    fun clear()
}

/**
 * A sink that can draw a diagnostic as more than one line: a headline plus indented frames,
 * with the `file:line` fragments clickable (ticket 04). Plain sinks keep receiving text.
 */
interface StructuredConsoleSink : ConsoleSink {
    fun appendDiagnostic(diagnostic: ScriptDiagnostic)
}

/**
 * The single owner of the interactive session (ADR-0005): script runs, REPL
 * evaluations and resets all go through here, serialized on one background thread
 * (ADR-0018) so the editor and the console can never interleave execution-core work.
 *
 * Callbacks and console writes may arrive on the executor thread; the UI adapts.
 *
 * ## Generation
 *
 * [stop] bumps [generation] before it kills anything. Every submission remembers the
 * generation it was queued under and refuses to do anything once that number is stale:
 * no execution, no output, no status. Without this, a script that was printing while the
 * user pressed Stop would keep painting into a console that has just announced the state
 * was discarded — the single most confusing thing a Stop button can do.
 */
class SessionController(
    private val session: KtsSession,
    private val console: ConsoleSink,
    private val executor: Executor,
    private val onRunningChanged: (Boolean) -> Unit = {},
    private val onStateChanged: (SessionState) -> Unit = {},
    /**
     * True while a script is blocked on `readLine()` (ADR-0046 §5). The window turns it into
     * a prompt and a place for the answer; this class only knows that somebody is waiting.
     */
    private val onWaitingForInput: (Boolean) -> Unit = {},
    private val labels: AppText = UiText.current
) {

    private val pending = AtomicInteger(0)
    private val runsStarted = AtomicInteger(0)
    private val generation = AtomicLong(0)

    /** The run that may currently be asked for input; set and cleared on the worker thread. */
    @Volatile
    private var currentInput: ConsoleInput? = null

    /**
     * Where a background failure that has no console line to appear on is recorded (ADR-0068):
     * a warm-up the next Run will retry, or a completion answer that simply stays empty. Tests
     * replace this seam instead of writing into the real log.
     */
    internal var reportBackgroundFailure: (String, Throwable) -> Unit = { what, failure ->
        AppLog.report(what, failure)
    }

    init {
        session.addListener { event ->
            when (event) {
                is SessionEvent.StateChanged -> {
                    // The boundary marker for a session that just lost everything (ADR-0039).
                    // Written here, not at the call sites: Stop, Restart, a crash and a
                    // context change all reach this one transition, and a future fifth path
                    // gets the banner for free.
                    if (event.state == SessionState.Restarting) {
                        // A child that dies while the script waits on readLine() leaves the
                        // worker parked in ConsoleInput.read holding requestLock, and the
                        // replacement cannot start until that read ends: release it here,
                        // the same way stop() does, instead of waiting for a line or Stop
                        // (ADR-0071).
                        currentInput?.end()
                        console.appendNotice(RunBlocks.restart(event.discarded, text = labels))
                    }
                    onStateChanged(event.state)
                }
                is SessionEvent.Notice -> console.appendNotice("— ${event.message} —\n")
            }
        }
    }

    /** True while any submission — running or queued — is still in flight. */
    val isBusy: Boolean get() = pending.get() > 0

    val sessionState: SessionState get() = session.state

    /**
     * Warms the execution process for [path] without touching the console (ADR-0024, ADR-0026).
     * It shares the single background executor with runs, so a run queued right after a save
     * waits for the warm-up instead of racing it.
     *
     * No `args` are passed on purpose: they only matter while the session is empty, and at
     * that moment the window does not yet know what the next Run will ask for. Carrying the
     * last used arguments here would only move when the context switches, not whether.
     *
     * [workingDirectory] is the warm-up's cwd (ADR-0072); `null` lets the core derive the
     * document's folder, the panel supplies the launcher directory only for untitled runs.
     */
    fun prepare(path: String, args: List<String> = emptyList(), workingDirectory: String? = null) {
        var started = false
        try {
            executor.execute {
                started = true
                runCatching { session.prepare(path, args, workingDirectory) }.onFailure { failure ->
                    // A stop or context change cancels a warm-up by design; only a real failure is news.
                    if (failure !is SessionReplacedException) reportBackgroundFailure("session warm-up failed", failure)
                }
            }
        } catch (rejected: RuntimeException) {
            // A closed executor must not make opening a document throw out of the EDT; the
            // warm-up is optional, so losing it is reported and nothing else changes.
            if (started) throw rejected
            reportBackgroundFailure("session warm-up failed", rejected)
        }
    }

    fun runScript(
        source: String,
        path: String? = null,
        args: List<String> = emptyList(),
        documentName: String = labels["tab.untitled"],
        stdin: String = "",
        workingDirectory: String? = null,
        onResult: (ExecutionResult) -> Unit = {}
    ) = submit(
        { streams -> session.executeScript(source, path, args, stdin, streams, workingDirectory) },
        onResult,
        blockName = documentName,
        blockArgs = args
    )

    /**
     * Compiles the document and runs nothing (ticket 13).
     *
     * It shares the single background executor with runs, so a Check can never overlap one —
     * and because the core compiles without executing, a document full of `File(..).write()`
     * calls leaves the disk alone. The session is untouched too, which is why this does not
     * go through [reset] or [stop]: there is nothing to clean up after reading a file.
     *
     * An empty list means the document compiles; the footer says so, because a Check that
     * printed absolutely nothing would look like a key press that was lost.
     */
    fun check(
        source: String,
        path: String? = null,
        documentName: String = labels["tab.untitled"],
        onResult: (List<ScriptDiagnostic>) -> Unit = {}
    ) = submit(
        work = { _ -> ExecutionResult(stdout = "", stderr = "", errors = session.check(source, path)) },
        onResult = { onResult(it.errors) },
        blockName = documentName,
        action = RunBlocks.Action.Check
    )

    /**
     * Evaluates a shell fragment. [onResult] runs on the executor thread once the core has
     * answered — the Shell uses it to learn whether the fragment was `incomplete` and must
     * therefore be continued rather than reported (ticket 03).
     *
     * An incomplete fragment is not an error, so nothing is printed for it: the compiler's
     * "expecting more input" diagnostic would just look like a failure to the user.
     */
    fun evaluate(expression: String, onResult: (ExecutionResult) -> Unit = {}) =
        submit({ streams -> session.evaluate(expression, streams = streams) }, onResult, incompleteIsSilent = true)

    fun reset() = submit({
        session.reset()
        console.appendNotice(labels["session.resetNotice"])
        null
    })

    /**
     * Completion and call tips (ADR-0050), off the event thread because the answer is a
     * protocol round trip.
     *
     * The `Ready` gate is the one the status bar shows: a cold session would pay a 3.4–3.7 s
     * spawn inside what the user thinks is a keystroke, and a busy one has nothing to answer
     * with (`ProcessSession` refuses those at once). Silent by design — "会话未就绪" for a
     * hint would be noisier than the missing hint.
     */
    fun complete(qualifier: String, onResult: (List<String>) -> Unit) {
        if (sessionState != SessionState.Ready || isBusy) return
        submitLookup("completion lookup failed", emptyList(), onResult) { runCatching { session.complete(qualifier) } }
    }

    fun callTip(callee: String, onResult: (String?) -> Unit) {
        if (sessionState != SessionState.Ready || isBusy) return
        submitLookup<String?>("call tip lookup failed", null, onResult) { runCatching { session.callTip(callee) } }
    }

    /**
     * Runs a lookup off the event thread and still settles its callback if the executor refuses
     * it (ADR-0069). `started` separates a genuine rejection from an exception thrown by a
     * task that an inline executor ran before returning; the latter must propagate, not be
     * mistaken for a second rejection and delivered twice.
     */
    private fun <T> submitLookup(what: String, fallback: T, onResult: (T) -> Unit, work: () -> Result<T>) {
        var started = false
        try {
            executor.execute {
                started = true
                val answer = work()
                answer.exceptionOrNull()?.takeUnless { it is SessionReplacedException }?.let {
                    reportBackgroundFailure(what, it)
                }
                onResult(answer.getOrDefault(fallback))
            }
        } catch (rejected: RuntimeException) {
            if (started) throw rejected
            reportBackgroundFailure(what, rejected)
            onResult(fallback)
        }
    }

    /**
     * Kills the execution process and discards everything queued behind it.
     *
     * Deliberately not routed through [executor]: that thread is blocked inside the request
     * we are trying to stop, so queueing the kill behind it would wait for the script to
     * finish — the one thing a Stop button must never do.
     */
    fun stop() {
        generation.incrementAndGet()
        // The worker is blocked in `take()`, not in a socket read: killing the child alone
        // would leave it waiting for an answer nobody can give any more.
        currentInput?.end()
        console.appendNotice(labels["session.stoppedNotice"])
        session.stop()
    }

    fun restart() {
        generation.incrementAndGet()
        currentInput?.end()
        console.appendNotice(labels["session.restartingNotice"])
        session.restart()
    }

    /**
     * Hands [line] to the script that is waiting for input (ADR-0046 §5).
     *
     * Safe to call when nothing is waiting: the window can only offer the gesture, and the
     * controller decides whether there is anybody to hear it.
     */
    fun sendInput(line: String): Boolean = currentInput?.answer(line) == true

    /** Ends the script's input stream: `readLine()` answers null from here on. */
    fun endInput() {
        currentInput?.end()
    }

    fun clearOutput() = console.clear()

    private fun submit(
        work: (RunStreams) -> ExecutionResult?,
        onResult: (ExecutionResult) -> Unit = {},
        incompleteIsSilent: Boolean = false,
        blockName: String? = null,
        blockArgs: List<String> = emptyList(),
        action: RunBlocks.Action = RunBlocks.Action.Run
    ) {
        if (pending.getAndIncrement() == 0) onRunningChanged(true)
        val queuedUnder = generation.get()
        // Timed from submission, not from the moment the executor picks it up: the number the
        // user cares about is "how long did pressing F5 cost me", queue included.
        val startedAt = System.nanoTime()
        if (blockName != null) {
            console.appendNotice(RunBlocks.header(action, blockName, blockArgs, text = labels))
            runsStarted.incrementAndGet()
            if (runsStarted.get() > RunBlocks.MAX_BLOCKS) console.trimRuns(RunBlocks.MAX_BLOCKS)
        }
        try {
            executor.execute {
                val input = ConsoleInput(
                    onAsk = { onWaitingForInput(true) },
                    onAnswer = { onWaitingForInput(false) }
                )
                currentInput = input
                try {
                    if (generation.get() == queuedUnder) {
                        work(RunStreams(streamingSink(queuedUnder), input))?.let {
                            deliver(it, queuedUnder, incompleteIsSilent)
                            if (blockName != null) closeBlock(action, it, startedAt, queuedUnder)
                            // A Stop during delivery discards the result itself too, not only its
                            // output: callers such as the REPL input or Check must not react to a
                            // run the user has already abandoned (ADR-0066).
                            if (generation.get() == queuedUnder) onResult(it)
                        }
                    }
                } catch (replaced: SessionReplacedException) {
                    // The user already knows: stop() wrote its own notice.
                } catch (exception: Exception) {
                    if (generation.get() == queuedUnder) {
                        reportFailure(exception)
                        console.appendNotice(RunBlocks.ended(elapsedSince(startedAt), labels))
                    } else {
                        // Stop/Restart already changed the screen, but a real execution failure
                        // that raced it is still a fact worth keeping in the log.
                        reportBackgroundFailure("execution failed after stop", exception)
                    }
                } finally {
                    // A run that ended without being answered must not leave the window
                    // saying "waiting for input" forever.
                    currentInput = null
                    onWaitingForInput(false)
                    finished()
                }
            }
        } catch (exception: RuntimeException) {
            // The executor rejected the task (for example during shutdown).
            reportFailure(exception)
            console.appendNotice(RunBlocks.ended(elapsedSince(startedAt), labels))
            finished()
        }
    }

    /**
     * The console gets each chunk as it arrives, not the whole run at the end (ADR-0046).
     *
     * The generation check is the same one [deliver] makes and for the same reason: a Stop
     * during a run must not be followed by more of its output. Because the sink is created
     * per submission, the number it compares against is the one that submission was queued
     * under — never "whatever is current when a chunk happens to arrive".
     */
    private fun streamingSink(queuedUnder: Long): OutputSink = OutputSink { channel, text ->
        if (generation.get() != queuedUnder) return@OutputSink
        when (channel) {
            OutputChannel.Stdout -> console.appendOutput(text)
            OutputChannel.Stderr -> console.appendError(text)
        }
    }

    /**
     * Closes the run block (ticket 06). A stopped run gets no footer: the stop notice already
     * says the results were discarded, and a duration next to it would read as if it finished.
     */
    private fun closeBlock(
        action: RunBlocks.Action,
        result: ExecutionResult,
        startedAt: Long,
        queuedUnder: Long
    ) {
        if (generation.get() != queuedUnder) return
        val elapsed = elapsedSince(startedAt)
        console.appendNotice(
            if (result.errors.isEmpty()) RunBlocks.done(action, elapsed, labels)
            else RunBlocks.failed(action, result.errors.size, elapsed, labels)
        )
    }

    private fun elapsedSince(startedAt: Long) = Duration.ofNanos(System.nanoTime() - startedAt)

    /**
     * One run's stdin, answered from the event thread while the worker thread blocks
     * (ADR-0046 §5).
     *
     * A blocking queue rather than a lock and a field: `take()` releases the thread, so Stop
     * and window repaints keep working while the script waits. `end()` is the only way out
     * besides an answer — EOF for the script, or the unblock that lets a discarded run
     * finish.
     */
    private class ConsoleInput(
        private val onAsk: () -> Unit,
        private val onAnswer: () -> Unit
    ) : InputSource {

        private val pending = LinkedBlockingQueue<InputLine>()
        private val lock = Any()
        private var awaitingLine = false

        override fun read(prompt: String?): InputLine {
            synchronized(lock) { awaitingLine = true }
            onAsk()
            val line = pending.take()
            synchronized(lock) { awaitingLine = false }
            onAnswer()
            return line
        }

        /**
         * One answer per pending read. A second Enter while the first answer is still on its
         * way to the window used to be queued and handed to the script's *next* readLine,
         * shifting every later answer by one line.
         */
        fun answer(line: String?): Boolean = synchronized(lock) {
            if (!awaitingLine) return false
            awaitingLine = false
            pending.put(InputLine(line, line == null))
            true
        }

        fun end() {
            // No further line belongs to a read that is being ended: a late answer must be
            // refused rather than queued behind the EOF (ADR-0071).
            synchronized(lock) { awaitingLine = false }
            pending.put(InputLine.EOF)
        }
    }

    private fun finished() {
        if (pending.decrementAndGet() == 0) onRunningChanged(false)
    }

    private fun deliver(result: ExecutionResult, queuedUnder: Long, incompleteIsSilent: Boolean) {
        // A stop may have landed while the result was in flight: the console has already said
        // the state was discarded, so printing this would contradict it.
        if (generation.get() != queuedUnder) return
        // Incomplete input is a request for more, not a failure: keep the console quiet.
        if (incompleteIsSilent && result.incomplete) return
        writeStreams(result, queuedUnder)
        writeDiagnostics(result, queuedUnder)
        writeValue(result, queuedUnder)
    }

    /**
     * Each segment re-checks the generation, not just the entry to [deliver]: a Stop can
     * arrive while one part is being written, and the remaining parts must not trail the
     * stop notice (ADR-0066).
     */
    private fun writeStreams(result: ExecutionResult, queuedUnder: Long) {
        if (generation.get() == queuedUnder && result.stdout.isNotEmpty()) {
            console.appendOutput(terminated(result.stdout))
        }
        if (generation.get() == queuedUnder && result.stderr.isNotEmpty()) {
            console.appendError(terminated(result.stderr))
        }
    }

    private fun writeDiagnostics(result: ExecutionResult, queuedUnder: Long) {
        if (generation.get() != queuedUnder) return
        for (diagnostic in result.errors) {
            if (generation.get() != queuedUnder) return
            showDiagnostic(diagnostic)
        }
    }

    private fun writeValue(result: ExecutionResult, queuedUnder: Long) {
        if (generation.get() != queuedUnder) return
        if (result.errors.isEmpty() && result.value != null) {
            val type = result.valueType?.let { "  ($it)" } ?: ""
            console.appendOutput("=> ${result.value}$type\n")
        }
    }

    /** The window can draw frames and links; a text-only sink gets the same words flattened. */
    private fun showDiagnostic(diagnostic: ScriptDiagnostic) {
        val structured = console as? StructuredConsoleSink
        if (structured != null) structured.appendDiagnostic(diagnostic)
        else console.appendDiagnostic(DiagnosticText.plainText(diagnostic, labels))
    }

    private fun reportFailure(exception: Exception) {
        console.appendDiagnostic(labels.format("session.executionFailed", exception.message ?: exception::class.simpleName))
    }

    private fun terminated(text: String) = if (text.endsWith("\n")) text else "$text\n"
}
