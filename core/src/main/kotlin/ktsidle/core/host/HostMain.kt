package ktsidle.core.host

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import ktsidle.core.DefaultKtsSession
import ktsidle.core.ExecutionResult
import ktsidle.core.OutputSink
import ktsidle.core.RunContext
import ktsidle.core.protocol.Capture
import ktsidle.core.protocol.EvalRequest
import ktsidle.core.protocol.EvalResponse
import ktsidle.core.protocol.Frames
import ktsidle.core.protocol.Hello
import ktsidle.core.protocol.OutputChannel
import ktsidle.core.protocol.OutputChunk
import ktsidle.core.protocol.PROTOCOL_VERSION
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
    val session = DefaultKtsSession(context)
    while (true) {
        // null means the parent closed the connection: nobody is left to answer, so stop.
        val request = try {
            Frames.readRequest(input)
        } catch (failure: Exception) {
            System.err.println("protocol error, closing: ${failure.message}")
            return
        } ?: return

        val response = handle(session, hello, request, RequestOutput(output, request.requestId))
        // The response is the last thing a request produces. [handle] closes the output
        // before returning, so no chunk can arrive after this frame (ADR-0046).
        synchronized(output) { Frames.writeResponse(output, response) }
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
                        stream
                    )
                )
            RequestKind.Evaluate ->
                answer(request.requestId, session.evaluate(request.source.orEmpty(), request.stdin, stream))
            // Check writes no stdout and touches no state: only the diagnostics matter, and
            // they ride back in the field the response already has for them (ticket 13).
            RequestKind.Check -> {
                val errors = session.check(request.source.orEmpty(), request.path ?: hello.path)
                answer(request.requestId, ExecutionResult(stdout = "", stderr = "", errors = errors))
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
            Frames.writeChunk(out, OutputChunk(requestId, channel, seq++, text))
        }
    }

    fun close() {
        synchronized(out) { closed = true }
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
