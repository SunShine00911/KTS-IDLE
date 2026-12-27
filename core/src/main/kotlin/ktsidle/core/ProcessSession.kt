package ktsidle.core

import ktsidle.core.i18n.CoreText

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import ktsidle.core.protocol.ChildFrame
import ktsidle.core.protocol.EvalRequest
import ktsidle.core.protocol.EvalResponse
import ktsidle.core.protocol.FrameTooLargeException
import ktsidle.core.protocol.Frames
import ktsidle.core.protocol.Hello
import ktsidle.core.protocol.MAX_FRAME_BYTES
import ktsidle.core.protocol.OutputChannel
import ktsidle.core.protocol.OutputChunk
import ktsidle.core.protocol.PROTOCOL_VERSION
import ktsidle.core.protocol.ProtocolException
import ktsidle.core.protocol.ReadRequest
import ktsidle.core.protocol.ReadResponse
import ktsidle.core.protocol.RequestKind
import ktsidle.core.protocol.ResponseStatus
import ktsidle.core.windows.ChildJob
import ktsidle.core.windows.JobObject
import kotlin.concurrent.withLock

/**
 * A [KtsSession] backed by a separate JVM (ADR-0023).
 *
 * One long-lived child serves every request; the parent owns the listening socket so the
 * child never has to report its port through stdio, and a one-time token proves the peer
 * is the process we started rather than anything else that grabbed the port.
 *
 * The child is started lazily and pre-warmed with a trivial evaluation: loading the script
 * compiler takes seconds and belongs in the user's reading time, not in their first F5.
 *
 * ## Why the locking looks like this
 *
 * [stop] has to work *while* another thread is blocked reading a response, so it cannot
 * take the lock that thread holds. The split is:
 *
 * - `requestLock` serialises "start if needed, then ask" — held across a blocking read.
 * - `spawnLock` serialises starting a child, because two threads must not race two
 *   `ServerSocket`s into existence.
 * - `synchronized(child)` guards one write/read pair on the wire.
 * - `stateLock` guards only the fields below and is never held while doing I/O.
 *
 * `stop()` takes `stateLock` for a few instructions, then closes the socket and destroys the
 * process: that is what unblocks the reader. Lock order everywhere is
 * `requestLock` → `spawnLock` → `child` → `stateLock`, and `stop()` never takes the first
 * three, which is what keeps it from deadlocking behind a hung script.
 */
class ProcessSession(
    private val javaExecutable: File = defaultJavaExecutable(),
    private val classpath: String = System.getProperty("java.class.path"),
    private val mainClass: String = "ktsidle.core.host.HostMainKt",
    private val startupTimeoutMs: Long = 60_000,
    /**
     * How long a request may stay silent before it is treated as a broken exchange, in
     * milliseconds. `0` — what production uses — means "wait as long as it takes": a slow
     * script is not a dead process, and only [stop] may decide that a request is over
     * (ADR-0027). The positive form exists so a test can provoke a failed exchange in
     * seconds instead of five minutes.
     */
    private val requestTimeoutMs: Int = 0,
    /**
     * Where the session's own diagnostics go — a listener that threw, the child's stderr, a
     * spawn that failed. Separate from script output on purpose, and replaceable so the
     * window can send it to `~/.kts-idle/logs/app.log` (ADR-0041).
     */
    private val log: (String) -> Unit = { line -> Log.write(line) }
) : KtsSession, AutoCloseable {

    private class Child(
        val process: Process,
        val socket: Socket,
        val input: DataInputStream,
        val output: DataOutputStream,
        /** Per-child job: terminating it ends grandchildren the script started (ADR-0061). */
        private val treeJob: JobObject? = null
    ) {
        /** Flipped under the state lock so exactly one path reports this death. */
        var deathHandled = false
        private val treeLock = Any()
        private var treeClosed = false

        val pid: Long get() = process.pid()
        val isAlive: Boolean get() = process.isAlive

        /** Closing the socket unblocks a reader; killing the process stops a `while (true)`. */
        fun kill() {
            runCatching { socket.close() }
            runCatching { if (process.isAlive) process.destroyForcibly() }
            closeTree()
        }

        /**
         * Ends anything the script started and releases the job handle (idempotent).
         *
         * Uses its own lock, not the `Child` monitor: an exchange holds that monitor while
         * blocked on a script's `readLine()`, and Stop must be able to tear the tree down
         * without waiting for the request that is being stopped (ADR-0061).
         */
        fun closeTree() {
            val job = synchronized(treeLock) {
                if (treeClosed) null else {
                    treeClosed = true
                    treeJob
                }
            } ?: return
            runCatching { job.terminate() }
            runCatching { job.close() }
        }

        /** Waits briefly for the exit code, so a just-died child reports the truth. */
        fun exitCode(): Int {
            runCatching { process.waitFor(2, TimeUnit.SECONDS) }
            return runCatching { process.exitValue() }.getOrDefault(-1)
        }
    }

    private val stateLock = Any()
    private val spawnLock = ReentrantLock()
    private val requestLock = ReentrantLock()
    private val listeners = CopyOnWriteArrayList<(SessionEvent) -> Unit>()
    private val requestIds = AtomicLong(0)
    private val replies = ReplyReader { line -> log(line) }

    /**
     * The classpath the child is started with, resolved once. The launcher hands us a
     * wildcard entry, which only means anything relative to the directory we were started in;
     * a child started somewhere else would not find its own main class (ADR-0023, ticket 51).
     */
    private val childClasspath: String by lazy { Classpath.absolutize(classpath) }

    private val lifecycle: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "kts-session-lifecycle").apply { isDaemon = true }
    }

    @Volatile
    private var child: Child? = null

    @Volatile
    private var generation = 0L

    /**
     * What the live child is bound to (ADR-0024). Kept across [stop] / [restart] / crash
     * recovery: the replacement serves the same document until a run asks for another.
     */
    @Volatile
    private var currentContext: RunContext? = null

    // ADR-0039: nothing has been asked for yet. `Starting` means a child is being spawned,
    // and at construction there is no child to spawn.
    @Volatile
    private var currentState: SessionState = SessionState.NotStarted

    @Volatile
    private var startupMillisValue = -1L

    @Volatile
    private var recoveryFailures = 0

    @Volatile
    private var closed = false

    override val state: SessionState get() = currentState

    /** PID of the running child, or null when it is not started. Used by the tests and the UI. */
    val childPid: Long? get() = child?.takeIf { it.isAlive }?.pid

    /** Milliseconds spent waiting for the child to become usable, including the warm-up. */
    val startupMillis: Long get() = startupMillisValue

    /** Starts the child if it is not already running. Safe to call from any thread. */
    fun start() {
        try {
            requestLock.withLock { ensureChild() }
        } catch (replaced: SessionReplacedException) {
            throw replaced
        } catch (failure: Exception) {
            setState(SessionState.Unavailable(failure.message ?: CoreText["core.process.startUnavailable"]))
            throw failure
        }
    }

    /**
     * Warms an idle session for [path] / [args] without running anything, so the first Run
     * does not pay the compiler warm-up. It never costs the user their variables: a session
     * that is already serving something is left exactly as it is (ADR-0026).
     *
     * Called from the UI thread's background executor, never from the EDT.
     */
    override fun prepare(path: String, args: List<String>, workingDirectory: String?) {
        val requested = RunContext.of(path, args, workingDirectory)
        if (!canPrewarm(requested)) return
        try {
            requestLock.withLock {
                // Checked again under the lock: a spawn or a stop may have finished while we
                // were waiting for it.
                if (canPrewarm(requested)) ensureChild(requested)
            }
        } catch (replaced: SessionReplacedException) {
            throw replaced
        } catch (failure: Exception) {
            setState(SessionState.Unavailable(failure.message ?: CoreText["core.process.startUnavailable"]))
            throw failure
        }
    }

    /**
     * A warm-up may fill an idle session, never move a bound one (ADR-0026).
     *
     * A live child already serves whatever the last Run asked for, so there is nothing to
     * warm. A *dead* child's binding still counts: ADR-0024 keeps the context across stop and
     * crash recovery, and moving it here would both contradict what the user saw and race the
     * recovery that is spawning the replacement.
     */
    private fun canPrewarm(requested: RunContext): Boolean {
        if (child?.isAlive == true) return false
        val bound = currentContext ?: return true
        return bound.sameAs(requested)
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
        // Diagnostics keep the caller's spelling of the path: the UI matches it against the
        // editor's own string, and a normalised form would silently fail to match.
        return request(RequestKind.ExecuteScript, source, requested, path, stdin, streams)
    }

    override fun evaluate(expression: String, stdin: String, streams: RunStreams): ExecutionResult =
        request(RequestKind.Evaluate, expression, stdin = stdin, streams = streams)

    override fun reset() {
        request(RequestKind.Reset, null)
    }

    /**
     * Compiles in the child and executes nothing (ticket 13).
     *
     * [path] travels as the document name for diagnostics, **not** as a run context: passing
     * `context = null` makes [ensureChild] accept whatever child is already running, instead
     * of retiring it for a context change. That is what keeps the promise "Check does not
     * reset the session" — a Check followed by Run uses the same `__FILE__` and `args`.
     */
    override fun check(source: String, path: String?): List<ScriptDiagnostic> =
        request(RequestKind.Check, source, documentPath = path).errors

    /**
     * Reflection in the child, not a probe expression (ADR-0050).
     *
     * These two never queue behind a run and never announce themselves as `Busy`: a
     * completion arrives after a keystroke, and flipping the status bar to "运行中…" for it
     * would make every key press look like a run (ticket v6-01 §5). The gate is `Ready` plus
     * an uncontended `requestLock`; when either fails the answer is empty immediately.
     */
    override fun complete(qualifier: String): List<String> =
        quiet.answer(RequestKind.Complete, qualifier)
            ?.lineSequence()
            ?.filter { it.isNotBlank() }
            ?.toList()
            .orEmpty()

    override fun callTip(callee: String): String? =
        quiet.answer(RequestKind.CallTip, callee)?.takeIf { it.isNotBlank() }

    /**
     * The quiet path in one place: a request that does not own the UI's "running" state.
     *
     * It still takes `requestLock`, because one exchange at a time is the protocol's rule,
     * but it uses `tryLock`: queueing behind a `while (true)` would turn every keystroke into
     * one more thread waiting for a script that may never end.
     */
    private val quiet = QuietRequest(
        lock = requestLock,
        isReady = { state == SessionState.Ready },
        ask = { kind, source -> request(kind = kind, source = source, quiet = true).value },
        log = log
    )

    /**
     * Kill and replace the execution process. Returns as soon as the old process is gone:
     * the replacement (0.5 s spawn + ~3.8 s compiler warm-up) runs on a lifecycle thread and
     * reports through [addListener]. Blocking here would freeze the window for four seconds,
     * which is exactly what the state [SessionState.Restarting] exists to avoid.
     */
    override fun stop() = replace()

    override fun restart() {
        recoveryFailures = 0
        replace()
    }

    override fun addListener(listener: (SessionEvent) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    override fun close() {
        val doomed = synchronized(stateLock) {
            if (closed) return
            closed = true
            generation++
            val running = child
            child = null
            running?.deathHandled = true
            running
        }
        lifecycle.shutdownNow()
        doomed?.kill()
    }

    // ---- requests -----------------------------------------------------------

    private fun request(
        kind: RequestKind,
        source: String?,
        context: RunContext? = null,
        documentPath: String? = context?.path?.toString(),
        stdin: String = "",
        streams: RunStreams = RunStreams(),
        /**
         * True for completion and call tips: no `Busy` push and no `Ready` restore. The
         * transitions that describe a real spawn (`Starting`, `Restarting`) are still
         * published by [ensureChild], because then a child really is coming up and the user
         * should see why nothing can run.
         */
        quiet: Boolean = false
    ): ExecutionResult {
        requestLock.withLock {
            val target = try {
                ensureChild(context)
            } catch (replaced: SessionReplacedException) {
                throw replaced
            } catch (failure: Exception) {
                setState(SessionState.Unavailable(failure.message ?: CoreText["core.process.startUnavailable"]))
                throw failure
            }
            val gen = synchronized(stateLock) { generation }
            if (!quiet) setState(SessionState.Busy)
            val reply = try {
                exchange(
                    target,
                    EvalRequest(kind, requestIds.incrementAndGet(), source, documentPath, stdin),
                    streams
                )
            } catch (failure: Exception) {
                onExchangeFailure(target, gen, failure)
            }
            if (synchronized(stateLock) { generation } != gen) {
                throw SessionReplacedException(CoreText.format("core.process.requestCancelled", reply.response.requestId))
            }
            if (!quiet) setState(SessionState.Ready)
            return reply.toResult()
        }
    }

    /**
     * Turns a failed exchange into the right exception, and makes sure the child it abandoned
     * is not left running (ADR-0027).
     */
    private fun onExchangeFailure(target: Child, gen: Long, failure: Exception): Nothing {
        if (synchronized(stateLock) { generation } != gen) {
            throw SessionReplacedException(CoreText.format("core.process.replacedCause", failure.message))
        }
        if (failure is ProtocolException) {
            // The child is alive and speaking; it sent a frame we refuse. The stream is
            // desynced either way, so the pipe has to go — but calling this "通信中断"
            // reports a cause that did not happen and hides the real one, which is that a
            // single response outgrew the protocol's ceiling (ADR-0042).
            val survived = target.isAlive
            if (survived) target.kill()
            val notice = if (failure is FrameTooLargeException) {
                CoreText.format("core.process.frameTooLargeNotice", MAX_FRAME_BYTES / (1024 * 1024))
            } else {
                CoreText.format("core.process.protocolErrorNotice", failure.message.orEmpty())
            }
            onChildExit(target, target.exitCode(), notice)
            throw SessionCrashedException(notice, failure)
        }
        if (failure is IOException) {
            // The pipe is gone either way: a dead child cannot answer, and a live one whose
            // connection broke never will. Killing the survivor before the recovery spawns
            // its replacement keeps exactly one execution process alive.
            //
            // Whether it died first is a race the OS can win by a few milliseconds: `halt`
            // closes the socket and exits almost at once, so `isAlive` read at the instant of
            // the EOF is still true on JDK 25 and the crash gets reported as a broken pipe.
            // Give the exit a moment to be reaped, and call anything still running a survivor.
            val exitedOnItsOwn = runCatching {
                target.process.waitFor(EXIT_GRACE_MS, TimeUnit.MILLISECONDS)
            }.getOrDefault(false)
            val survived = !exitedOnItsOwn
            if (survived) target.kill()
            val code = target.exitCode()
            onChildExit(
                target,
                code,
                if (survived) CoreText["core.process.commLostReset"]
                else CoreText.format("core.process.exitedReset", code)
            )
            throw SessionCrashedException(
                if (survived) CoreText["core.process.commLostKilled"] else CoreText.format("core.process.exitedShort", code),
                failure
            )
        }
        if (!target.isAlive) {
            val code = target.exitCode()
            onChildExit(target, code)
            throw SessionCrashedException(CoreText.format("core.process.exitedShort", code), failure)
        }
        setState(SessionState.Ready)
        throw IllegalStateException(CoreText.format("core.process.communicationFailed", failure.message), failure)
    }

    /**
     * One request and everything the child says before its answer (ADR-0046): a stream of
     * output chunks, then exactly one terminating response.
     *
     * [output] decides what happens to the chunks. With a sink they are handed over as they
     * arrive and the returned text is empty; without one they are collected, which is what
     * the contract tests and the warm-up want. The wire has exactly one copy either way.
     */
    private fun exchange(target: Child, request: EvalRequest, streams: RunStreams = RunStreams()): Reply =
        synchronized(target) {
            Frames.writeRequest(target.output, request)
            replies.read(target.input, target.output, request.requestId, streams)
        }

    // ---- child lifecycle ----------------------------------------------------

    private fun replace() {
        val doomed = synchronized(stateLock) {
            if (closed) return
            generation++
            val running = child
            child = null
            running?.deathHandled = true
            running
        }
        // ADR-0039: the banner has to name the document that is losing its variables. Read
        // here, where the context is still the old one — `currentContext` only moves after
        // the replacement has warmed up.
        setState(SessionState.Restarting, discarded = currentContext?.displayName)
        doomed?.kill()
        submitRecovery()
    }

    private fun ensureChild(requested: RunContext? = null): Child {
        child?.takeIf { it.isAlive && matches(requested) }?.let { return it }
        spawnLock.withLock {
            child?.takeIf { it.isAlive && matches(requested) }?.let { return it }
            check(!closed) { CoreText["core.process.sessionClosed"] }
            if (requested != null && !matches(requested)) retireChild()
            openChild(initial = startupMillisValue < 0, context = requested ?: currentContext)
            return child ?: error(CoreText["core.process.notReady"])
        }
    }

    /** True when the live child already serves [requested]; a null request accepts any. */
    private fun matches(requested: RunContext?): Boolean {
        if (requested == null) return true
        val current = currentContext ?: return false
        return current.sameAs(requested)
    }

    /**
     * Detaches and kills the current child because the run context changed. Marking it as
     * handled keeps `onExit` from reporting a crash and starting a recovery that would race
     * the spawn we are about to do.
     */
    private fun retireChild() {
        val doomed = synchronized(stateLock) {
            val running = child
            child = null
            running?.deathHandled = true
            running
        }
        doomed?.kill()
    }

    private fun openChild(initial: Boolean, context: RunContext?) {
        val gen = synchronized(stateLock) { generation }
        if (closed) throw SessionReplacedException(CoreText["core.process.replaced"])
        // On the way up the old context is still in the field, so this is also the document
        // whose variables the replacement is about to discard (ADR-0039).
        setState(
            if (initial) SessionState.Starting else SessionState.Restarting,
            discarded = if (initial) null else currentContext?.displayName
        )
        val startedAt = System.nanoTime()
        val spawned = connect(context)
        synchronized(stateLock) {
            if (closed || generation != gen) {
                spawned.deathHandled = true
                spawned.kill()
                throw SessionReplacedException(CoreText["core.process.replaced"])
            }
            child = spawned
        }
        // Registered after the child is in the field, so a later stop() can reach it.
        spawned.process.onExit().thenAccept { exited ->
            guardExitCallback(log) {
                onChildExit(spawned, runCatching { exited.exitValue() }.getOrDefault(-1))
            }
        }
        try {
            warmUp(spawned)
        } catch (failure: Exception) {
            val replaced = synchronized(stateLock) {
                if (child === spawned) child = null
                spawned.deathHandled = true
                generation != gen || closed
            }
            spawned.kill()
            if (replaced) throw SessionReplacedException(CoreText["core.process.replaced"])
            throw IllegalStateException(CoreText.format("core.process.prewarmFailed", failure.message), failure)
        }
        // From here on the connection waits as long as the script does (ADR-0027): 0 means no
        // read timeout, and only stop() may end a request.
        spawned.socket.soTimeout = requestTimeoutMs
        if (synchronized(stateLock) { generation } != gen) throw SessionReplacedException(CoreText["core.process.replaced"])
        // A context change is a reset the user must see: variables are gone (ADR-0024).
        val previous = currentContext
        if (previous != null && context != null && !previous.sameAs(context)) {
            notify(SessionEvent.Notice(CoreText.format("core.process.contextChanged", context.displayName)))
        }
        currentContext = context
        startupMillisValue = (System.nanoTime() - startedAt) / 1_000_000
        recoveryFailures = 0
        setState(SessionState.Ready)
    }

    /** Loads the compiler inside the child so the first real run is not the slow one. */
    private fun warmUp(target: Child) {
        exchange(target, EvalRequest(RequestKind.Evaluate, requestIds.incrementAndGet(), "1 + 1"))
    }

    /** One recovery attempt at a time; the executor is single-threaded, so they queue. */
    private fun submitRecovery() {
        runCatching { lifecycle.execute { recover() } }.onFailure { failure ->
            if (!closed) {
                log("[session] recovery could not be scheduled: " + failure.javaClass.name + ": " + failure.message)
            }
        }
    }

    private fun recover() {
        if (closed) return
        try {
            requestLock.withLock {
                if (closed) return
                if (child?.isAlive == true) return
                openChild(initial = false, context = currentContext)
            }
            recoveryFailures = 0
        } catch (replaced: SessionReplacedException) {
            // A newer stop or restart owns the outcome; reporting here would fight it.
        } catch (failure: Exception) {
            recoveryFailures++
            if (recoveryFailures >= MAX_RECOVERY_ATTEMPTS) {
                val reason = failure.message ?: failure::class.simpleName ?: CoreText["core.session.unknownReason"]
                setState(SessionState.Unavailable(reason))
                notify(SessionEvent.Notice(CoreText.format("core.process.recoveryFailed", reason)))
            } else {
                submitRecovery()
            }
        }
    }

    /**
     * Called from both the `onExit` handler and a failed read, whichever gets there first.
     * The child is detached exactly once, so a crash recovers once even if both paths fire.
     */
    private fun onChildExit(
        target: Child,
        exitCode: Int,
        message: String = CoreText.format("core.process.exitedReset", exitCode)
    ) {
        val owns = synchronized(stateLock) {
            if (closed || child !== target || target.deathHandled) {
                false
            } else {
                target.deathHandled = true
                child = null
                true
            }
        }
        if (!owns) return
        notify(SessionEvent.Notice(message))
        // A dying child takes its descendants with it: they belong to the run, not to the window.
        target.closeTree()
        // A crashed child is a restart like any other: the banner marks the boundary between
        // the output that belonged to the dead session and everything after it (ADR-0039).
        setState(SessionState.Restarting, discarded = currentContext?.displayName)
        submitRecovery()
    }

    private fun connect(context: RunContext?): Child {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val token = UUID.randomUUID().toString()
        var process: Process? = null
        var treeJob: JobObject? = null
        var connection: Socket? = null
        try {
            server.soTimeout = startupTimeoutMs.toInt()
            val started = ProcessBuilder(
                javaExecutable.absolutePath,
                "-Dfile.encoding=UTF-8",
                "-Dktsidle.language=${CoreText.language.tag}",
                "-cp",
                childClasspath,
                mainClass,
                "--port",
                server.localPort.toString(),
                "--token",
                token
            ).apply {
                // The child's stderr is diagnostics about the host itself, never user
                // output, so it belongs in the parent's console for troubleshooting.
                redirectErrorStream(false)
                // ADR-0072: relative paths in the script resolve against the document's
                // folder. A child started without a context keeps the launcher's directory.
                if (context != null) directory(context.workingDirectory.toFile())
            }.start()
            process = started
            // Ticket 12: bind it to the process-wide job *before* accepting the connection.
            // accept() blocks, and that is exactly the window a force-killed parent leaves
            // behind — assigning afterwards would protect only the children that got lucky.
            if (!ChildJob.assign(started) && JobObject.isEnabled() && JobObject.isWindows) {
                log("[session] could not bind the execution process to the job object; force-kill protection is weaker")
            }
            // A second, per-child job lets Stop terminate the process tree this run started
            // without touching any other execution process (ADR-0061).
            val job = ChildJob.isolate(started, log)
            treeJob = job
            drainChildError(started)
            drainChildOutput(started, log)

            val accepted = server.accept()
            connection = accepted
            // The handshake is still start-up: a child that connects but never answers the
            // hello must time out instead of holding requestLock forever.
            accepted.soTimeout = startupTimeoutMs.toInt()
            accepted.tcpNoDelay = true
            val sink = DataOutputStream(BufferedOutputStream(accepted.getOutputStream()))
            val source = DataInputStream(BufferedInputStream(accepted.getInputStream()))

            // Length-prefixed strings, not writeUTF: a path with non-ASCII segments can
            // exceed the 64 KB modified-UTF limit.
            Frames.writeHello(
                sink,
                Hello(token, PROTOCOL_VERSION, context?.path?.toString(), context?.args ?: emptyList())
            )
            val childVersion = Frames.readHelloAck(source)
            check(childVersion == PROTOCOL_VERSION) {
                CoreText.format("core.process.protocolMismatch", PROTOCOL_VERSION, childVersion)
            }
            // The warm-up is still start-up: it keeps the start-up budget, not the request
            // budget. A cold compiler answer takes ~3.8 s, and a host that accepts but never
            // answers must not hang the caller forever.
            return Child(started, accepted, source, sink, job)
        } catch (failure: Exception) {
            // The launcher that needs this most hides stderr (`start javaw`), so the reason a
            // spawn failed has to reach the log before the exception is rethrown (ADR-0041).
            log("[session] cannot start the execution process: ${failure::class.java.name}: ${failure.message}")
            failure.stackTrace.take(LOG_FRAMES).forEach { frame -> log("[session]     at $frame") }
            // A failed handshake is still a spawned tree: close the socket, end the child and
            // release its job so grandchildren do not survive as leaked processes (ADR-0066).
            runCatching { connection?.close() }
            runCatching { process?.destroyForcibly() }
            runCatching { treeJob?.terminate() }
            runCatching { treeJob?.close() }
            throw IllegalStateException(CoreText.format("core.process.startFailed", failure.message), failure)
        } finally {
            runCatching { server.close() }
        }
    }

    /**
     * Publishes a transition. [discarded] is the document whose session is going away, and
     * only means anything for [SessionState.Restarting]; the console banner carries it so a
     * reader can tell whose variables died on that line (ADR-0039).
     */
    private fun setState(next: SessionState, discarded: String? = null) {
        val previous = synchronized(stateLock) {
            val old = currentState
            currentState = next
            old
        }
        if (previous != next) notify(SessionEvent.StateChanged(next, discarded))
    }

    private fun notify(event: SessionEvent) {
        listeners.forEach { listener ->
            runCatching { listener(event) }.onFailure { failure ->
                log("[session] a listener failed: ${failure::class.java.name}: ${failure.message}")
                failure.stackTrace.take(LOG_FRAMES).forEach { frame -> log("[session]     at $frame") }
            }
        }
    }

    /**
     * The child's stderr is diagnostics about the host itself, never user output. It goes to
     * the same place as everything else: with `javaw` there is no console to print to.
     */
    private fun drainChildError(childProcess: Process) {
        val thread = Thread({
            runCatching {
                childProcess.errorStream.bufferedReader().forEachLine { line ->
                    if (line.isNotBlank()) log("[host] $line")
                }
            }
        }, "kts-host-stderr")
        thread.isDaemon = true
        thread.start()
    }

    private companion object {
        /** One automatic retry per crash; a second failure surfaces as [SessionState.Unavailable]. */
        const val MAX_RECOVERY_ATTEMPTS = 2

        /** A spawn failure's stack is short; the point is the exception chain, not every frame. */
        const val LOG_FRAMES = 12

        /**
         * How long a broken pipe gets before the child it came from counts as alive (ADR-0027).
         * Long enough for a just-exited process to be reaped, short enough that a genuinely
         * hung child is still killed without the user noticing the wait.
         */
        const val EXIT_GRACE_MS = 200L

        fun defaultJavaExecutable(): File {
            val home = System.getProperty("java.home")
            val name = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "java.exe" else "java"
            return File(File(home, "bin"), name)
        }
    }
}

/**
 * The child's stdout is not part of the protocol (chunks travel over the socket). A thread
 * the script left behind can still print after its request ended, straight into this pipe;
 * nobody reading it would fill the 64 KB pipe buffer and block that thread forever
 * (ADR-0061).
 */
private fun drainChildOutput(childProcess: Process, log: (String) -> Unit) {
    val thread = Thread({
        runCatching {
            childProcess.inputStream.bufferedReader().forEachLine { line ->
                if (line.isNotBlank()) log("[host-out] $line")
            }
        }
    }, "kts-host-stdout")
    thread.isDaemon = true
    thread.start()
}

/**
 * Reads one request's replies off the wire (ADR-0046).
 *
 * It is a separate object from [ProcessSession] for two reasons: the frame loop is a
 * different concern from process lifetime, and the class it used to live in was already at
 * its function budget.
 */
private class ReplyReader(private val log: (String) -> Unit) {

    /**
     * Consumes frames until the terminating response. Chunks before it are either handed to
     * [output] or collected into the returned text — never both.
     */
    fun read(input: InputStream, output: DataOutputStream, requestId: Long, streams: RunStreams): Reply {
        val collected = if (streams.output == null) Collector() else null
        var expected = 0L
        while (true) {
            val frame = Frames.readChildFrame(input)
                ?: throw EOFException(CoreText.format("core.process.childClosedRequest", requestId))
            when (frame) {
                is ChildFrame.Answer -> return Reply(
                    response = frame.response,
                    stdout = collected?.stdout?.toString() ?: "",
                    stderr = collected?.stderr?.toString() ?: ""
                )
                is ChildFrame.Output ->
                    expected = accept(frame.chunk, requestId, expected, streams.output, collected)
                is ChildFrame.Read -> answer(output, frame.request, requestId, streams.input)
            }
        }
    }

    /**
     * A script is blocked until this returns. With no input source — the contract tests, the
     * warm-up — the honest answer is end-of-stream, which is exactly what v0.1 did for an
     * empty stdin (ADR-0046 §5).
     */
    private fun answer(output: DataOutputStream, request: ReadRequest, currentRequest: Long, source: InputSource?) {
        // A stale read request belongs to a run that already ended; answering it from this
        // run's input would steal the line the new script is waiting for.
        val line = if (request.requestId != currentRequest) {
            InputLine.EOF
        } else {
            source?.read(request.prompt) ?: InputLine.EOF
        }
        synchronized(output) { Frames.writeReadResponse(output, ReadResponse(request.requestId, line.text, line.eof)) }
    }

    /** Returns the next expected sequence number. */
    private fun accept(
        chunk: OutputChunk,
        requestId: Long,
        expected: Long,
        output: OutputSink?,
        collected: Collector?
    ): Long {
        // A chunk for another request means the two sides disagree about where one request
        // ended; guessing which one is real would corrupt both.
        if (chunk.requestId != requestId) {
            throw ProtocolException(CoreText.format("core.process.outputChunkWrongRequest", chunk.requestId, requestId))
        }
        // TCP preserves order, so a gap is a bug on one side. Log it and keep the text:
        // dropping output to punish a counter would punish the user.
        if (chunk.seq != expected) {
            log(CoreText.format("core.process.outputSeqGap", expected, chunk.seq))
        }
        if (output != null) output.accept(chunk.channel, chunk.text) else collected?.add(chunk.channel, chunk.text)
        return chunk.seq + 1
    }

    /** The text a caller that asked for no sink gets back, one builder per stream. */
    private class Collector {
        val stdout = StringBuilder()
        val stderr = StringBuilder()

        fun add(channel: OutputChannel, text: String) {
            (if (channel == OutputChannel.Stdout) stdout else stderr).append(text)
        }
    }
}

/**
 * Gate plus `tryLock` for completion and call tips (ADR-0050 §5).
 *
 * Split from [ProcessSession] because it is a different concern — "answer only when idle,
 * never queue" — and because the session class was already at its function budget.
 */
private class QuietRequest(
    private val lock: ReentrantLock,
    private val isReady: () -> Boolean,
    private val ask: (RequestKind, String) -> String?,
    private val log: (String) -> Unit
) {
    /** Any failure answers null: a missing popup is small, a thrown keystroke is not. */
    fun answer(kind: RequestKind, source: String): String? {
        if (!isReady()) return null
        if (!lock.tryLock()) return null
        try {
            // Checked again under the lock: a stop may have retired the child while we
            // waited for the tryLock to succeed.
            if (!isReady()) return null
            return ask(kind, source)
        } catch (failure: Exception) {
            log("[session] ${kind.name} failed: ${failure::class.java.name}: ${failure.message}")
            return null
        } finally {
            lock.unlock()
        }
    }
}

/** What one exchange produced: the terminating frame plus the text collected here, if any. */
private class Reply(val response: EvalResponse, val stdout: String, val stderr: String) {

    fun toResult() = ExecutionResult(
        stdout = stdout,
        stderr = stderr,
        errors = response.diagnostics.map { wire ->
            ScriptDiagnostic(
                message = wire.message,
                severity = wire.severity,
                path = wire.path,
                line = wire.line,
                column = wire.column,
                frames = wire.frames.map {
                    ScriptFrame(it.className, it.methodName, it.fileName, it.line, it.isUserCode)
                }
            )
        },
        value = response.value,
        valueType = response.valueType,
        incomplete = response.status == ResponseStatus.Incomplete
    )
}

/**
 * Last-resort guard for the child's `onExit` callback (ADR-0070).
 *
 * The callback runs on the process-exit completion thread, where a thrown exception is
 * swallowed by the future and the session is left stuck in Restarting with no recovery
 * and no log line. Whatever goes wrong inside it — even an [Error] — is written to [log].
 */
internal fun guardExitCallback(log: (String) -> Unit, body: () -> Unit) {
    try {
        body()
    } catch (failure: Throwable) {
        log("[session] child exit handler failed: ${failure.javaClass.name}: ${failure.message}")
        failure.stackTrace.take(EXIT_HANDLER_LOG_FRAMES).forEach { frame -> log("[session]     at $frame") }
    }
}

private const val EXIT_HANDLER_LOG_FRAMES = 12
