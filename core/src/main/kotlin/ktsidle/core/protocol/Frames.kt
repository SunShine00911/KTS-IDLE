package ktsidle.core.protocol

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import ktsidle.core.DiagnosticSeverity

/**
 * Protocol between the UI process and the execution process (ADR-0023).
 *
 * One frame is a 4-byte big-endian length followed by that many payload bytes. The payload
 * is written in a fixed order, so no schema or JSON library is involved: a hand-written
 * codec stays readable and cannot drift between the two sides silently, because
 * `FramesTest` decodes what it encoded.
 *
 * Strings carry their own byte length. `DataOutputStream.writeUTF` is deliberately unused:
 * it caps at 64 KB and would truncate a script that prints a large value.
 *
 * Version 2 (ticket 04) added the document path on requests and the severity, path and
 * stack frames of a diagnostic on responses. Version 3 (ticket 07) moved the run context —
 * document path and command-line arguments — into the handshake, because `__FILE__` and
 * `args` are fixed when the execution process starts (ADR-0024). Version 4 (ticket 13)
 * added [RequestKind.Check], which reuses the request layout of `ExecuteScript` and carries
 * diagnostics in the same response field, so no frame gained a byte. Version 5 (ticket 31)
 * added the run's standard input to every request that carries a source — it is per run,
 * not per process, so it belongs on the request rather than in the handshake (ADR-0037).
 *
 * Both ends ship in the same bundle, so the handshake version check turns any mismatch into
 * a startup error instead of a silent drift.
 */
const val PROTOCOL_VERSION: Int = 5

/** Refuse absurd frames before allocating: a corrupt length must not become an OOM. */
const val MAX_FRAME_BYTES: Int = 64 * 1024 * 1024

enum class RequestKind(val code: Byte) {
    ExecuteScript(1),
    Evaluate(2),
    Reset(3),

    /**
     * Compile the document and report diagnostics; run nothing (ticket 13). Layout is the
     * same as [ExecuteScript] — source plus document path — because the child needs the path
     * to name the file in a diagnostic. It is *not* a run context: the answer must not
     * change `__FILE__`, `args` or the session.
     */
    Check(4);

    companion object {
        fun fromCode(code: Byte): RequestKind =
            entries.firstOrNull { it.code == code }
                ?: throw ProtocolException("未知的请求类型：$code")
    }
}

enum class ResponseStatus(val code: Byte) {
    Ok(0),
    Incomplete(1),
    Error(2);

    companion object {
        fun fromCode(code: Byte): ResponseStatus =
            entries.firstOrNull { it.code == code }
                ?: throw ProtocolException("未知的响应状态：$code")
    }
}

/**
 * A diagnostic as it crosses the process boundary (ticket 04). Mirrors `ScriptDiagnostic`
 * field for field; the mapping lives in `HostMain` and `ProcessSession` so neither the host
 * nor the window needs to know how the codec lays the fields out.
 */
data class WireDiagnostic(
    val message: String,
    val severity: DiagnosticSeverity,
    val path: String?,
    val line: Int?,
    val column: Int?,
    val frames: List<WireFrame>
)

data class WireFrame(
    val className: String,
    val methodName: String,
    val fileName: String?,
    val line: Int?,
    val isUserCode: Boolean
)

/** Serialised by name in [Frames]; the ordinal would silently shift if the enum is reordered. */
private fun DiagnosticSeverity.wireCode(): Byte = when (this) {
    DiagnosticSeverity.Error -> 0
    DiagnosticSeverity.Warning -> 1
    DiagnosticSeverity.Info -> 2
}

private fun severityFromWire(code: Byte): DiagnosticSeverity =
    DiagnosticSeverity.entries.firstOrNull { it.wireCode() == code } ?: DiagnosticSeverity.Error

/**
 * What the parent tells the child at connect time: which document and which arguments this
 * process is bound to. Null [path] means "no context yet" — the child falls back to the
 * placeholder name and the first real run replaces it.
 */
data class Hello(
    val token: String,
    val version: Int,
    val path: String?,
    val args: List<String>
)

data class EvalRequest(
    val kind: RequestKind,
    val requestId: Long,
    val source: String?,
    val path: String? = null,
    /**
     * Text the script may read from `System.in` (ticket 31). Empty means "the stream ends
     * immediately" — the child wires an empty `ByteArrayInputStream`, never a pipe nobody
     * closes, because a read on that pipe waits forever (ADR-0037).
     */
    val stdin: String = ""
)

data class EvalResponse(
    val requestId: Long,
    val status: ResponseStatus,
    val stdout: String,
    val stderr: String,
    val value: String?,
    val valueType: String?,
    val diagnostics: List<WireDiagnostic>
)

class ProtocolException(message: String) : IOException(message)

object Frames {

    /** Arguments are bounded so a corrupt frame cannot turn into an enormous allocation. */
    private const val MAX_ARGS = 4096


    fun writeHello(out: OutputStream, hello: Hello) {
        writeFrame(out) { sink ->
            sink.writeString(hello.token)
            sink.writeInt(hello.version)
            sink.writeString(hello.path)
            sink.writeInt(hello.args.size)
            hello.args.forEach { sink.writeString(it) }
        }
    }

    /** Returns null on a clean end of stream: the child closed before saying anything. */
    fun readHello(input: InputStream): Hello? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        val token = source.readString() ?: ""
        val version = source.readInt()
        val path = source.readString()
        val argCount = source.readInt()
        if (argCount < 0 || argCount > MAX_ARGS) throw ProtocolException("参数个数超出上限：$argCount")
        val args = ArrayList<String>(argCount)
        repeat(argCount) { args += source.readString() ?: "" }
        return Hello(token, version, path, args)
    }

    /** The child's one-word answer: the protocol version it is willing to speak. */
    fun writeHelloAck(out: OutputStream, version: Int) {
        DataOutputStream(out).apply {
            writeInt(version)
            flush()
        }
    }

    fun readHelloAck(input: InputStream): Int {
        val stream = if (input is DataInputStream) input else DataInputStream(input)
        return stream.readInt()
    }

    fun writeRequest(out: OutputStream, request: EvalRequest) {
        writeFrame(out) { sink ->
            sink.writeByte(request.kind.code.toInt())
            sink.writeLong(request.requestId)
            // Reset is the only kind that carries no payload. Everything else — including
            // Check, which needs both the source and the document path — writes the same
            // triple, so adding a kind means deciding whether it belongs in this list.
            if (request.kind != RequestKind.Reset) {
                sink.writeString(request.source)
                sink.writeString(request.path)
                sink.writeString(request.stdin)
            }
        }
    }

    /** Returns null on a clean end of stream; a partial frame raises [EOFException]. */
    fun readRequest(input: InputStream): EvalRequest? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        val kind = RequestKind.fromCode(source.readByte())
        val requestId = source.readLong()
        // Mirrors writeRequest: Reset is the only kind without a source, path and stdin.
        if (kind == RequestKind.Reset) return EvalRequest(kind, requestId, null)
        val text = source.readString()
        val path = source.readString()
        val stdin = source.readString() ?: ""
        return EvalRequest(kind, requestId, text, path, stdin)
    }

    fun writeResponse(out: OutputStream, response: EvalResponse) {
        writeFrame(out) { sink ->
            sink.writeLong(response.requestId)
            sink.writeByte(response.status.code.toInt())
            sink.writeString(response.stdout)
            sink.writeString(response.stderr)
            if (response.value == null && response.valueType == null) {
                sink.writeByte(0)
            } else {
                sink.writeByte(1)
                sink.writeString(response.value)
                sink.writeString(response.valueType)
            }
            sink.writeInt(response.diagnostics.size)
            response.diagnostics.forEach { diagnostic ->
                sink.writeString(diagnostic.message)
                sink.writeByte(diagnostic.severity.wireCode().toInt())
                sink.writeString(diagnostic.path)
                sink.writeInt(diagnostic.line ?: -1)
                sink.writeInt(diagnostic.column ?: -1)
                sink.writeInt(diagnostic.frames.size)
                diagnostic.frames.forEach { frame ->
                    sink.writeString(frame.className)
                    sink.writeString(frame.methodName)
                    sink.writeString(frame.fileName)
                    sink.writeInt(frame.line ?: -1)
                    sink.writeByte(if (frame.isUserCode) 1 else 0)
                }
            }
        }
    }

    fun readResponse(input: InputStream): EvalResponse? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        val requestId = source.readLong()
        val status = ResponseStatus.fromCode(source.readByte())
        val stdout = source.readString() ?: ""
        val stderr = source.readString() ?: ""
        var value: String? = null
        var valueType: String? = null
        if (source.readByte().toInt() != 0) {
            value = source.readString()
            valueType = source.readString()
        }
        val count = source.readInt()
        val diagnostics = ArrayList<WireDiagnostic>(count.coerceAtMost(256))
        repeat(count.coerceAtLeast(0)) {
            val message = source.readString() ?: ""
            val severity = severityFromWire(source.readByte())
            val path = source.readString()
            val line = source.readInt().takeIf { it >= 0 }
            val column = source.readInt().takeIf { it >= 0 }
            val frameCount = source.readInt()
            val frames = ArrayList<WireFrame>(frameCount.coerceAtMost(256))
            repeat(frameCount.coerceAtLeast(0)) {
                frames += WireFrame(
                    className = source.readString() ?: "",
                    methodName = source.readString() ?: "",
                    fileName = source.readString(),
                    line = source.readInt().takeIf { it >= 0 },
                    isUserCode = source.readByte().toInt() != 0
                )
            }
            diagnostics += WireDiagnostic(message, severity, path, line, column, frames)
        }
        return EvalResponse(requestId, status, stdout, stderr, value, valueType, diagnostics)
    }

    private fun writeFrame(out: OutputStream, body: (DataOutputStream) -> Unit) {
        val buffer = ByteArrayOutputStream()
        val sink = DataOutputStream(buffer)
        body(sink)
        sink.flush()
        val payload = buffer.toByteArray()
        if (payload.size > MAX_FRAME_BYTES) {
            throw ProtocolException("帧超过上限：${payload.size} > $MAX_FRAME_BYTES")
        }
        DataOutputStream(out).apply {
            writeInt(payload.size)
            write(payload)
            flush()
        }
    }

    private fun readPayload(input: InputStream): DataInputStream? {
        // No buffering wrapper here: a BufferedInputStream created per call would swallow
        // bytes that belong to the next frame.
        val stream = if (input is DataInputStream) input else DataInputStream(input)
        val length = try {
            stream.readInt()
        } catch (eof: EOFException) {
            return null // clean end of stream: the peer closed the connection
        }
        if (length < 0 || length > MAX_FRAME_BYTES) {
            throw ProtocolException("帧长度超过上限或为负：$length（上限 $MAX_FRAME_BYTES）")
        }
        val payload = ByteArray(length)
        try {
            stream.readFully(payload)
        } catch (eof: EOFException) {
            throw EOFException("帧被截断：声明 $length 字节，实际不足")
        }
        return DataInputStream(payload.inputStream())
    }

    private fun DataOutputStream.writeString(value: String?) {
        if (value == null) {
            writeInt(-1)
            return
        }
        val bytes = value.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readString(): String? {
        val size = readInt()
        if (size < 0) return null
        if (size > MAX_FRAME_BYTES) throw ProtocolException("字符串长度超过上限：$size")
        val bytes = ByteArray(size)
        readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }
}
