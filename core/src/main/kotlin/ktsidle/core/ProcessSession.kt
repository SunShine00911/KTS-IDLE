package ktsidle.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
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
import ktsidle.core.protocol.EvalRequest
import ktsidle.core.protocol.EvalResponse
import ktsidle.core.protocol.Frames
import ktsidle.core.protocol.Hello
import ktsidle.core.protocol.MAX_FRAME_BYTES
import ktsidle.core.protocol.PROTOCOL_VERSION
import ktsidle.core.protocol.ProtocolException
import ktsidle.core.protocol.RequestKind
import ktsidle.core.protocol.ResponseStatus
import ktsidle.core.windows.ChildJob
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
        val output: DataOutputStream
    ) {
        /** Flipped under the state lock so exactly one path reports this death. */
        var deathHandled = false

        val pid: Long get() = process.pid()
        val isAlive: Boolean get() = process.isAlive

        /** Closing the socket unblocks a reader; killing the process stops a `while (true)`. */
        fun kill() {
            runCatching { socket.close() }
            runCatching { if (process.isAlive) process.destroyForcibly() }
        }
    }

    private val stateLock = Any()
    private val spawnLock = ReentrantLock()
    private val requestLock = ReentrantLock()
    private val listeners = CopyOnWriteArrayList<(SessionEvent) -> Unit>()
    private val requestIds = AtomicLong(0)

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
            setState(SessionState.Unavailable(failure.message ?: "执行进程无法启动"))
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
    override fun prepare(path: String, args: List<String>) {
        val requested = RunContext.of(path, args)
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
            setState(SessionState.Unavailable(failure.message ?: "执行进程无法启动"))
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

    override fun executeScript(source: String, path: String?, args: List<String>, stdin: String): ExecutionResult {
        val requested = RunContext.of(path ?: throw MissingRunContextException(), args)
        // Diagnostics keep the caller's spelling of the path: the UI matches it against the
        // editor's own string, and a normalised form would silently fail to match.
        return request(RequestKind.ExecuteScript, source, requested, path, stdin)
    }

    override fun evaluate(expression: String, stdin: String): ExecutionResult =
        request(RequestKind.Evaluate, expression, stdin = stdin)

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
        stdin: String = ""
    ): ExecutionResult {
        requestLock.withLock {
            val target = try {
                ensureChild(context)
            } catch (replaced: SessionReplacedException) {
                throw replaced
            } catch (failure: Exception) {
                setState(SessionState.Unavailable(failure.message ?: "执行进程无法启动"))
                throw failure
            }
            val gen = synchronized(stateLock) { generation }
            setState(SessionState.Busy)
            val response = try {
                exchange(target, EvalRequest(kind, requestIds.incrementAndGet(), source, documentPath, stdin))
            } catch (failure: Exception) {
                onExchangeFailure(target, gen, failure)
            }
            if (synchronized(stateLock) { generation } != gen) {
                throw SessionReplacedException("请求 #${response.requestId} 已被停止操作作废")
            }
            setState(SessionState.Ready)
            return response.toResult()
        }
    }

    /**
     * Turns a failed exchange into the right exception, and makes sure the child it abandoned
     * is not left running (ADR-0027).
     */
    private fun onExchangeFailure(target: Child, gen: Long, failure: Exception): Nothing {
        if (synchronized(stateLock) { generation } != gen) {
            throw SessionReplacedException("执行进程已被替换：${failure.message}")
        }
        if (failure is ProtocolException) {
            // The child is alive and speaking; it sent a frame we refuse. The stream is
            // desynced either way, so the pipe has to go — but calling this "通信中断"
            // reports a cause that did not happen and hides the real one, which is that a
            // single response outgrew the protocol's ceiling (ADR-0042).
            val survived = target.isAlive
            if (survived) target.kill()
            val notice = "本次结果超过协议单帧上限（${MAX_FRAME_BYTES / (1024 * 1024)} MB），" +
                "已丢弃该次结果并重置会话"
            onChildExit(target, exitCodeOf(target), notice)
            throw SessionCrashedException(notice, failure)
        }
        if (failure is IOException) {
            // The pipe is gone either way: a dead child cannot answer, and a live one whose
            // connection broke never will. Killing the survivor before the recovery spawns
            // its replacement keeps exactly one execution process alive.
            val survived = target.isAlive
            if (survived) target.kill()
            val code = exitCodeOf(target)
            onChildExit(
                target,
                code,
                if (survived) "执行进程通信中断，已终止该进程，会话已重置"
                else "执行进程已退出（code $code），会话已重置"
            )
            throw SessionCrashedException(
                if (survived) "执行进程通信中断，已终止该进程" else "执行进程已退出（code $code）",
                failure
            )
        }
        if (!target.isAlive) {
            val code = exitCodeOf(target)
            onChildExit(target, code)
            throw SessionCrashedException("执行进程已退出（code $code）", failure)
        }
        setState(SessionState.Ready)
        throw IllegalStateException("执行进程通信失败：${failure.message}", failure)
    }

    private fun exchange(target: Child, request: EvalRequest): EvalResponse = synchronized(target) {
        Frames.writeRequest(target.output, request)
        Frames.readResponse(target.input)
            ?: throw EOFException("执行进程关闭了连接（请求 #${request.requestId}）")
    }

    private fun EvalResponse.toResult() = ExecutionResult(
        stdout = stdout,
        stderr = stderr,
        errors = diagnostics.map { wire ->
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
        value = value,
        valueType = valueType,
        incomplete = status == ResponseStatus.Incomplete
    )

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
            check(!closed) { "会话已关闭" }
            if (requested != null && !matches(requested)) retireChild()
            openChild(initial = startupMillisValue < 0, context = requested ?: currentContext)
            return child ?: error("执行进程尚未就绪")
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
                throw SessionReplacedException("执行进程已被替换")
            }
            child = spawned
        }
        // Registered after the child is in the field, so a later stop() can reach it.
        spawned.process.onExit().thenAccept { exited ->
            onChildExit(spawned, runCatching { exited.exitValue() }.getOrDefault(-1))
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
            if (replaced) throw SessionReplacedException("执行进程已被替换")
            throw IllegalStateException("执行进程预热失败：${failure.message}", failure)
        }
        // From here on the connection waits as long as the script does (ADR-0027): 0 means no
        // read timeout, and only stop() may end a request.
        spawned.socket.soTimeout = requestTimeoutMs
        if (synchronized(stateLock) { generation } != gen) throw SessionReplacedException("执行进程已被替换")
        // A context change is a reset the user must see: variables are gone (ADR-0024).
        val previous = currentContext
        if (previous != null && context != null && !previous.sameAs(context)) {
            notify(SessionEvent.Notice("运行上下文已改变，会话已重置（文件：${context.displayName}）"))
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
        runCatching { lifecycle.execute { recover() } }
    }

    private fun recover() {
        if (closed) return
        try {
            requestLock.withLock {
                if (child?.isAlive == true) return
                openChild(initial = false, context = currentContext)
            }
            recoveryFailures = 0
        } catch (replaced: SessionReplacedException) {
            // A newer stop or restart owns the outcome; reporting here would fight it.
        } catch (failure: Exception) {
            recoveryFailures++
            if (recoveryFailures >= MAX_RECOVERY_ATTEMPTS) {
                val reason = failure.message ?: failure::class.simpleName ?: "未知原因"
                setState(SessionState.Unavailable(reason))
                notify(SessionEvent.Notice("执行进程无法恢复：$reason"))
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
        message: String = "执行进程已退出（code $exitCode），会话已重置"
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
        // A crashed child is a restart like any other: the banner marks the boundary between
        // the output that belonged to the dead session and everything after it (ADR-0039).
        setState(SessionState.Restarting, discarded = currentContext?.displayName)
        submitRecovery()
    }

    private fun connect(context: RunContext?): Child {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val token = UUID.randomUUID().toString()
        var process: Process? = null
        try {
            server.soTimeout = startupTimeoutMs.toInt()
            val started = ProcessBuilder(
                javaExecutable.absolutePath,
                "-Dfile.encoding=UTF-8",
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
            }.start()
            process = started
            // Ticket 12: bind it to the process-wide job *before* accepting the connection.
            // accept() blocks, and that is exactly the window a force-killed parent leaves
            // behind — assigning afterwards would protect only the children that got lucky.
            ChildJob.assign(started)
            drainChildError(started)

            val connection = server.accept()
            connection.tcpNoDelay = true
            val sink = DataOutputStream(BufferedOutputStream(connection.getOutputStream()))
            val source = DataInputStream(BufferedInputStream(connection.getInputStream()))

            // Length-prefixed strings, not writeUTF: a path with non-ASCII segments can
            // exceed the 64 KB modified-UTF limit.
            Frames.writeHello(
                sink,
                Hello(token, PROTOCOL_VERSION, context?.path?.toString(), context?.args ?: emptyList())
            )
            val childVersion = Frames.readHelloAck(source)
            check(childVersion == PROTOCOL_VERSION) {
                "执行进程协议版本不匹配：期望 $PROTOCOL_VERSION，实际 $childVersion"
            }
            // The handshake and the warm-up are still start-up: they keep the start-up budget,
            // not the request budget. A cold compiler answer takes ~3.8 s, and a host that
            // accepts but never answers must not hang the caller forever.
            connection.soTimeout = startupTimeoutMs.toInt()
            return Child(started, connection, source, sink)
        } catch (failure: Exception) {
            // The launcher that needs this most hides stderr (`start javaw`), so the reason a
            // spawn failed has to reach the log before the exception is rethrown (ADR-0041).
            log("[session] cannot start the execution process: ${failure::class.java.name}: ${failure.message}")
            failure.stackTrace.take(LOG_FRAMES).forEach { frame -> log("[session]     at $frame") }
            runCatching { process?.destroyForcibly() }
            throw IllegalStateException("无法启动执行进程：${failure.message}", failure)
        } finally {
            runCatching { server.close() }
        }
    }

    private fun exitCodeOf(target: Child): Int {
        runCatching { target.process.waitFor(2, TimeUnit.SECONDS) }
        return runCatching { target.process.exitValue() }.getOrDefault(-1)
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

        fun defaultJavaExecutable(): File {
            val home = System.getProperty("java.home")
            val name = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "java.exe" else "java"
            return File(File(home, "bin"), name)
        }
    }
}
