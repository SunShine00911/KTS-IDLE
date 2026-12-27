package ktsidle.core.host

import ktsidle.core.i18n.CoreText

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import ktsidle.core.DefaultKtsSession
import ktsidle.core.ExecutionResult
import ktsidle.core.InputLine
import ktsidle.core.OutputSink
import ktsidle.core.RunContext
import ktsidle.core.RunStreams
import ktsidle.core.StdinChannel
import ktsidle.core.protocol.Capture
import ktsidle.core.protocol.EvalRequest
import ktsidle.core.protocol.EvalResponse
import ktsidle.core.protocol.Frames
import ktsidle.core.protocol.Hello
import ktsidle.core.protocol.HostFrames
import ktsidle.core.protocol.OutputChannel
import ktsidle.core.protocol.OutputChunk
import ktsidle.core.protocol.ParentFrame
import ktsidle.core.protocol.PROTOCOL_VERSION
import ktsidle.core.protocol.ReadRequest
import ktsidle.core.protocol.ReadResponse
import ktsidle.core.protocol.RequestKind
import ktsidle.core.protocol.ResponseStatus
import ktsidle.core.protocol.WireDiagnostic
import ktsidle.core.protocol.WireFrame
import kotlin.system.exitProcess

/**
 * Entry point of the execution process (ADR-0023).
 *
 * The parent owns the listening socket; this process dials back and then serves requests
 * until the parent closes the connection. Everything it needs on the wire is defined in
 * `protocol/Frames.kt`; nothing here depends on Swing or on the application module, so the
 * same class runs from the launch bundle and from the tests.
 *
 * The child never writes protocol bytes to stdio: a script can print to fd 1/2 freely.
 */
fun main(args: Array<String>) {
    val port = option(args, "--port")?.toIntOrNull()
    val token = option(args, "--token")
    if (port == null || token == null) {
        System.err.println("usage: ktsidle.core.host.HostMainKt --port <n> --token <token>")
        exitProcess(2)
    }

    val socket = try {
        Socket(InetAddress.getLoopbackAddress(), port)
    } catch (failure: Exception) {
        System.err.println("cannot reach the parent process on port $port: ${failure.message}")
        exitProcess(4)
    }

    socket.use { connection ->
        connection.tcpNoDelay = true
        val input = DataInputStream(BufferedInputStream(connection.getInputStream()))
        val output = DataOutputStream(BufferedOutputStream(connection.getOutputStream()))

        val hello = try {
            handshake(input, output, token)
        } catch (failure: Exception) {
            System.err.println("handshake failed: ${failure.message}")
            exitProcess(3)
        } ?: exitProcess(3)

        serve(input, output, hello)
    }
    exitProcess(0)
}

/**
 * Reads the run context and refuses to serve a build it cannot speak (ADR-0024).
 * Returns null when the connection is unusable; the caller exits with code 3.
 */
private fun handshake(input: DataInputStream, output: DataOutputStream, token: String): Hello? {
    val hello = Frames.readHello(input)
    if (hello == null) {
        System.err.println("handshake failed: the parent closed the connection")
        return null
    }
    if (hello.token != token) {
        System.err.println("token mismatch: another process is listening on this port")
        return null
    }
    if (hello.version != PROTOCOL_VERSION) {
        System.err.println("protocol mismatch: parent=${hello.version} child=$PROTOCOL_VERSION")
        return null
    }
    Frames.writeHelloAck(output, PROTOCOL_VERSION)
    return hello
}

private fun serve(input: DataInputStream, output: DataOutputStream, hello: Hello) {
    // The engine is built once, for this process's context; requests only carry the path so
    // diagnostics can name the document (ADR-0024).
    val context = hello.path?.let { RunContext.of(it, hello.args) }
    // One reader thread owns the socket's input: the serve loop reads requests from a queue
    // and a blocked stdin read waits on a mailbox, so two threads never read the same
    // DataInputStream (ADR-0061).
    val inbox = ParentInbox(input)
    val serveThread = Thread.currentThread()
    // The child is the only side that can block on a read, so the handshake lives here and
    // the session just asks it for a line (ADR-0046 §5).
    val link = ParentLink(output, inbox)
    var currentRequest = -1L
    val session = DefaultKtsSession(context) { preset, flush ->
        // Bound to the request that created the channel, and only that request's serving
        // thread may draw from it: a thread the script left behind resolves the
        // process-wide System.in late, during the next request, and inherited that
        // request's channel otherwise (ADR-0061).
        val requestId = currentRequest
        StdinChannel(preset, { prompt ->
            if (Thread.currentThread() !== serveThread) InputLine.EOF else link.read(requestId, prompt)
        }, flush)
    }
    while (true) {
        // null means the parent closed the connection or the stream broke.
        val request = inbox.nextRequest() ?: return

        currentRequest = request.requestId
        link.beginRequest(request.requestId)
        val response = try {
            handle(session, hello, request, RequestOutput(output, request.requestId))
        } finally {
            // A leftover thread reading stdin now sees EOF instead of blocking on a request
            // nobody serves.
            link.endRequest(request.requestId)
            currentRequest = -1L
        }
        // The response is the last thing a request produces. [handle] closes the output
        // before returning, so no chunk can arrive after this frame (ADR-0046).
        synchronized(output) { HostFrames.writeResponse(output, response) }
    }
}

/**
 * Answers one request. The `finally` is the ordering rule: the stream is closed **before**
 * the caller writes the terminating frame, because a chunk that arrived after it would be
 * read as belonging to the next request.
 */
private fun handle(
    session: DefaultKtsSession,
    hello: Hello,
    request: EvalRequest,
    stream: RequestOutput
): EvalResponse {
    try {
        return when (request.kind) {
            // `hello.args` is part of this process's context: passing it again keeps the
            // request from looking like an argument change and rebuilding the engine.
            // `request.stdin` is not: it rides on the request, because two runs of the same
            // document may want different input (ADR-0037).
            RequestKind.ExecuteScript ->
                answer(
                    request.requestId,
                    session.executeScript(
                        request.source.orEmpty(),
                        request.path,
                        hello.args,
                        request.stdin,
                        RunStreams(output = stream)
                    )
                )
            RequestKind.Evaluate ->
                answer(
                    request.requestId,
                    session.evaluate(request.source.orEmpty(), request.stdin, RunStreams(output = stream))
                )
            // Check writes no stdout and touches no state: only the diagnostics matter, and
            // they ride back in the field the response already has for them (ticket 13).
            RequestKind.Check -> {
                val errors = session.check(request.source.orEmpty(), request.path ?: hello.path)
                answer(request.requestId, ExecutionResult(stdout = "", stderr = "", errors = errors))
            }
            // Completion answers from reflection only (ADR-0050): no compile, no output, no
            // history entry. Names ride in `value`, newline-separated like every other string.
            RequestKind.Complete -> {
                val names = session.complete(request.source.orEmpty())
                answer(request.requestId, ExecutionResult(stdout = "", stderr = "", value = names.joinToString("\n")))
            }
            RequestKind.CallTip -> {
                val tip = session.callTip(request.source.orEmpty())
                answer(request.requestId, ExecutionResult(stdout = "", stderr = "", value = tip))
            }
            RequestKind.Reset -> {
                session.reset()
                EvalResponse(
                    requestId = request.requestId,
                    status = ResponseStatus.Ok,
                    value = null,
                    valueType = null,
                    diagnostics = emptyList()
                )
            }
        }
    } finally {
        stream.close()
    }
}

/**
 * Sends a run's output as it happens, one chunk a frame (ADR-0046).
 *
 * The lock is not paranoia: a script may print from a thread it started, and that thread
 * competes with the request thread for the same socket. Every write to the wire takes this
 * lock, so frames never interleave even when bytes were produced out of order — the chunk
 * stream's order is still *a* single order, which is what the console needs.
 */
private class RequestOutput(private val out: DataOutputStream, private val requestId: Long) : OutputSink {

    private var seq = 0L
    private var closed = false
    private var lateWritesReported = false

    override fun accept(channel: OutputChannel, text: String) {
        if (text.isEmpty()) return
        synchronized(out) {
            if (closed) {
                // A thread the script left behind still holds the PrintStream we swapped in.
                // Its bytes belong to no request, so they are dropped — but said once, not
                // silently, because a vanished line is exactly the kind of bug that is
                // impossible to find later.
                if (!lateWritesReported) {
                    lateWritesReported = true
                    System.err.println("[host] a thread kept printing after its request ended; dropped")
                }
                return
            }
            HostFrames.writeChunk(out, OutputChunk(requestId, channel, seq++, text))
        }
    }

    fun close() {
        synchronized(out) { closed = true }
    }
}

/**
 * The child's side of the input handshake (ADR-0046 §5).
 *
 * One request is being served at a time, but each channel still carries the request id it
 * was created for: a thread left behind by a finished run must not answer for the next one.
 * The whole read (write request, wait for answer) holds one lock so two threads never read
 * the same socket at once; writing still shares the output monitor with the chunk writer so
 * a prompt and a chunk never interleave on the wire.
 *
 * There is no timeout: the window may take as long as the person in front of it needs.
 */
private class ParentLink(private val output: DataOutputStream, private val inbox: ParentInbox) {

    private val lock = Any()

    @Volatile
    private var activeRequestId: Long = -1

    fun beginRequest(requestId: Long) {
        activeRequestId = requestId
    }

    fun endRequest(requestId: Long) {
        if (activeRequestId == requestId) activeRequestId = -1
    }

    fun read(requestId: Long, prompt: String?): InputLine {
        synchronized(lock) {
            if (requestId != activeRequestId) return InputLine.EOF
            val waiter = LinkedBlockingQueue<ReadResponse?>()
            if (!inbox.expectReply(waiter)) return InputLine.EOF
            try {
                synchronized(output) { HostFrames.writeReadRequest(output, ReadRequest(requestId, prompt)) }
                val response = waiter.take()
                    ?: throw EOFException(CoreText.format("core.host.parentClosedRead", requestId))
                if (requestId != activeRequestId) return InputLine.EOF
                return InputLine(response.line, response.eof)
            } finally {
                inbox.releaseReply(waiter)
            }
        }
    }
}

/**
 * The one thread allowed to read the socket, and the hand-off to the serve loop and the
 * blocked stdin reader (ADR-0061).
 *
 * Requests queue up for [nextRequest]; a [ParentFrame.ReadReply] is dropped into the
 * mailbox of the read that is waiting for it. When the stream ends or breaks, a waiting
 * read gets `null` (EOF) immediately instead of hanging on a socket nobody reads.
 */
private class ParentInbox(input: DataInputStream) {

    private sealed interface Event {
        data class Request(val request: EvalRequest) : Event
        data class Failure(val failure: Throwable) : Event
        data object End : Event
    }

    private val events = LinkedBlockingQueue<Event>()
    private val lock = Any()
    private var replyWaiter: LinkedBlockingQueue<ReadResponse?>? = null
    private var closed = false

    init {
        Thread({ pump(input) }, "kts-host-reader").apply {
            isDaemon = true
            start()
        }
    }

    private fun pump(input: DataInputStream) {
        try {
            while (true) {
                val frame = Frames.readParentFrame(input) ?: break
                when (frame) {
                    is ParentFrame.Request -> events.put(Event.Request(frame.request))
                    is ParentFrame.ReadReply -> synchronized(lock) { replyWaiter }?.put(frame.response)
                }
            }
            events.put(Event.End)
        } catch (failure: Throwable) {
            // An Error — an oversized frame allocation is the realistic one — must still close
            // the request queue, or the serve thread waits on events.take() forever while the
            // parent waits on a reply that can never come (ADR-0069).
            events.put(Event.Failure(failure))
        } finally {
            val waiter = synchronized(lock) {
                closed = true
                replyWaiter.also { replyWaiter = null }
            }
            waiter?.offer(null)
        }
    }

    fun nextRequest(): EvalRequest? = when (val event = events.take()) {
        is Event.Request -> event.request
        is Event.End -> null
        is Event.Failure -> {
            System.err.println("protocol error, closing: ${event.failure.message}")
            null
        }
    }

    fun expectReply(waiter: LinkedBlockingQueue<ReadResponse?>): Boolean = synchronized(lock) {
        if (closed) return@synchronized false
        replyWaiter = waiter
        true
    }

    fun releaseReply(waiter: LinkedBlockingQueue<ReadResponse?>) {
        synchronized(lock) { if (replyWaiter === waiter) replyWaiter = null }
    }
}

private fun answer(requestId: Long, result: ExecutionResult): EvalResponse = EvalResponse(
    requestId = requestId,
    status = when {
        result.incomplete -> ResponseStatus.Incomplete
        result.errors.isEmpty() -> ResponseStatus.Ok
        else -> ResponseStatus.Error
    },
    // Output no longer rides here: it left as chunks while the script ran (ADR-0046).
    value = result.value?.let { Capture.limit(it, Capture.MAX_VALUE_BYTES) },
    valueType = result.valueType,
    diagnostics = result.errors.map { diagnostic ->
        WireDiagnostic(
            message = diagnostic.message,
            severity = diagnostic.severity,
            path = diagnostic.path,
            line = diagnostic.line,
            column = diagnostic.column,
            frames = diagnostic.frames.map {
                WireFrame(it.className, it.methodName, it.fileName, it.line, it.isUserCode)
            }
        )
    }
)

private fun option(args: Array<String>, name: String): String? {
    val index = args.indexOf(name)
    return if (index >= 0 && index + 1 < args.size) args[index + 1] else null
}
