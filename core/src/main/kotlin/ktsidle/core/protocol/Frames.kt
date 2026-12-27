package ktsidle.core.protocol

import ktsidle.core.i18n.CoreText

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
 * Version 6 (ADR-0046) made output a stream of [OutputChunk] frames and **removed**
 * `EvalResponse.stdout/stderr`: two sources for the same bytes would sooner or later
 * disagree about who owns the truth. Child → parent frames also gained a one-byte type tag,
 * because a response is no longer the only thing the child sends.
 *
 * Version 7 (ADR-0050) added [RequestKind.Complete] and [RequestKind.CallTip]. Both reuse the
 * request layout of `Evaluate` — the `source` slot carries the qualifier or callee — and the
 * answer rides in `value`, so no frame gained a byte. The version still had to move: a v6
 * child would reject the unknown kinds only after the user's first keystroke.
 *
 * Both ends ship in the same bundle, so the handshake version check turns any mismatch into
 * a startup error instead of a silent drift.
 */
const val PROTOCOL_VERSION: Int = 7

/**
 * First byte of every frame (ADR-0046). One byte, not a new envelope: the length prefix and
 * the hand-written bodies stay exactly as they were. File-private because both directions
 * live in this file, and no caller outside it has any business looking at a tag.
 */
private const val TAG_RESPONSE = 0
private const val TAG_OUTPUT = 1
private const val TAG_READ_REQUEST = 2
private const val TAG_REQUEST = 0
private const val TAG_READ_RESPONSE = 1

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
    Check(4),

    /**
     * Candidate names for a qualifier (ADR-0050, ticket v6-01). The `source` slot carries the
     * qualifier — empty for the session's own namespace — and `value` answers with names
     * separated by newlines. Reflection only: no compile, no user code, no history entry.
     */
    Complete(5),

    /**
     * One formatted signature for a callee (ADR-0050, ticket v6-01). The `source` slot
     * carries the callee; `value` is one line, or null when there is nothing to show.
     */
    CallTip(6);

    companion object {
        fun fromCode(code: Byte): RequestKind =
            entries.firstOrNull { it.code == code }
                ?: throw ProtocolException(CoreText.format("core.protocol.unknownRequestKind", code))
    }
}

enum class ResponseStatus(val code: Byte) {
    Ok(0),
    Incomplete(1),
    Error(2);

    companion object {
        fun fromCode(code: Byte): ResponseStatus =
            entries.firstOrNull { it.code == code }
                ?: throw ProtocolException(CoreText.format("core.protocol.unknownResponseStatus", code))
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

/**
 * Which standard stream a chunk came from (ADR-0046). Both travel on one wire and in one
 * order; the label is only for the console's colouring, never for ordering.
 */
enum class OutputChannel(val code: Byte) {
    Stdout(0),
    Stderr(1);

    companion object {
        fun fromCode(code: Byte): OutputChannel =
            entries.firstOrNull { it.code == code }
                ?: throw ProtocolException(CoreText.format("core.protocol.unknownOutputChannel", code))
    }
}

/**
 * One piece of a run's output, sent while the run is still going (ADR-0046).
 *
 * [seq] starts at 0 for each request and grows by one per chunk. TCP already preserves
 * order, so a gap can only mean a bug on one side; the parent logs it rather than trusting
 * a stream it cannot reconstruct.
 */
data class OutputChunk(
    val requestId: Long,
    val channel: OutputChannel,
    val seq: Long,
    val text: String
)

/**
 * The script wants a line of input and is blocked until it gets one (ADR-0046 §5).
 *
 * [prompt] is reserved: the script's own `print("> ")` already reached the console as
 * output, so the window does not repeat it. The field exists so a later version can let a
 * script announce its prompt without changing the frame layout.
 */
data class ReadRequest(val requestId: Long, val prompt: String? = null)

/** The window's answer to [ReadRequest]: one line, or the end of the stream. */
data class ReadResponse(val requestId: Long, val line: String? = null, val eof: Boolean = false)

/**
 * What the child can send (ADR-0046). Before v6 every child frame was a response; now a
 * one-byte tag says which of these it is.
 */
sealed interface ChildFrame {
    data class Output(val chunk: OutputChunk) : ChildFrame
    data class Read(val request: ReadRequest) : ChildFrame
    data class Answer(val response: EvalResponse) : ChildFrame
}

/**
 * What the child can read from the parent: a new request, or the answer to a read request.
 * One reader thread owns the input stream and dispatches these, so the serve loop and the
 * stdin waiter never race each other for the next frame (ADR-0061).
 */
sealed interface ParentFrame {
    data class Request(val request: EvalRequest) : ParentFrame
    data class ReadReply(val response: ReadResponse) : ParentFrame
}

/**
 * The terminating frame of a request. It no longer carries the run's output: that arrives
 * as [OutputChunk]s *before* this frame, and keeping both would leave two answers to "what
 * did it print?" (ADR-0046).
 */
data class EvalResponse(
    val requestId: Long,
    val status: ResponseStatus,
    val value: String?,
    val valueType: String?,
    val diagnostics: List<WireDiagnostic>
)

open class ProtocolException(message: String) : IOException(message)

/** A frame whose declared size exceeds [MAX_FRAME_BYTES]; the reason differs from other protocol errors. */
class FrameTooLargeException(message: String) : ProtocolException(message)

/**
 * The stream ended in the middle of a frame: inside its 4-byte length prefix (1–3 bytes
 * before the peer closed) or inside the payload the prefix declared (ADR-0073). A
 * [ProtocolException] on purpose — the parent reports a protocol failure, not a clean exit.
 */
class FrameTruncatedException(message: String) : ProtocolException(message)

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
        if (argCount < 0 || argCount > MAX_ARGS) throw ProtocolException(CoreText.format("core.protocol.argCountTooLarge", argCount))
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
            sink.writeByte(TAG_REQUEST)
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

    /** Returns null on a clean end of stream; a partial frame raises [FrameTruncatedException]. */
    fun readRequest(input: InputStream): EvalRequest? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        val tag = source.readByte().toInt()
        if (tag != TAG_REQUEST) throw ProtocolException(CoreText.format("core.protocol.expectedRequestFrame", tag))
        return readRequestFrom(source)
    }

    /**
     * Reads whichever frame the parent sent. The child's single reader uses this instead of
     * [readRequest]: a read answer arrives while the request that asked for it is still
     * running, and two threads reading one stream would steal each other's frames.
     */
    fun readParentFrame(input: InputStream): ParentFrame? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        return when (val tag = source.readByte().toInt()) {
            TAG_REQUEST -> ParentFrame.Request(readRequestFrom(source))
            TAG_READ_RESPONSE -> ParentFrame.ReadReply(readReadResponseFrom(source))
            else -> throw ProtocolException(CoreText.format("core.protocol.expectedRequestFrame", tag))
        }
    }

    fun writeReadResponse(out: OutputStream, response: ReadResponse) {
        writeFrame(out) { sink ->
            sink.writeByte(TAG_READ_RESPONSE)
            sink.writeLong(response.requestId)
            sink.writeByte(if (response.eof) 1 else 0)
            sink.writeString(response.line)
        }
    }

    /** The child's side of the handshake: it is blocked waiting for exactly this frame. */
    fun readReadResponse(input: InputStream): ReadResponse? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        val tag = source.readByte().toInt()
        if (tag != TAG_READ_RESPONSE) throw ProtocolException(CoreText.format("core.protocol.expectedReadResponseFrame", tag))
        return readReadResponseFrom(source)
    }

    /**
     * Reads whatever the child sent, tagged: output, a request for input, or the terminating
     * response.
     *
     * The parent's read loop uses this rather than [readResponse], because between the
     * request and its answer the child is allowed to speak more than once (ADR-0046).
     * Returns null on a clean end of stream.
     */
    fun readChildFrame(input: InputStream): ChildFrame? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        return when (val tag = source.readByte().toInt()) {
            TAG_RESPONSE -> ChildFrame.Answer(readResponseBody(source))
            TAG_OUTPUT -> ChildFrame.Output(
                OutputChunk(
                    requestId = source.readLong(),
                    channel = OutputChannel.fromCode(source.readByte()),
                    seq = source.readLong(),
                    text = source.readString() ?: ""
                )
            )
            TAG_READ_REQUEST -> ChildFrame.Read(
                ReadRequest(source.readLong(), source.readString())
            )
            else -> throw ProtocolException(CoreText.format("core.protocol.unknownChildFrame", tag))
        }
    }

    /**
     * Reads one frame that must be a response. Kept for code and tests that know the child
     * has nothing else to say; a chunk here is a protocol error, not something to skip —
     * silently dropping output would be the very divergence v6 removes.
     */
    fun readResponse(input: InputStream): EvalResponse? {
        val payload = readPayload(input) ?: return null
        val source = DataInputStream(payload)
        val tag = source.readByte().toInt()
        if (tag != TAG_RESPONSE) throw ProtocolException(CoreText.format("core.protocol.expectedResponseFrame", tag))
        return readResponseBody(source)
    }
}

private fun readRequestFrom(source: DataInputStream): EvalRequest {
    val kind = RequestKind.fromCode(source.readByte())
    val requestId = source.readLong()
    // Mirrors writeRequest: Reset is the only kind without a source, path and stdin.
    if (kind == RequestKind.Reset) return EvalRequest(kind, requestId, null)
    val text = source.readString()
    val path = source.readString()
    val stdin = source.readString() ?: ""
    return EvalRequest(kind, requestId, text, path, stdin)
}

private fun readReadResponseFrom(source: DataInputStream): ReadResponse {
    val requestId = source.readLong()
    val eof = source.readByte().toInt() != 0
    val line = source.readString()
    return ReadResponse(requestId, line, eof)
}

/**
 * Reads one length-prefixed frame, or returns null when the peer closed before a new frame
 * began. Only an immediate EOF is clean: 1–3 bytes of the 4-byte length prefix, or a
 * payload shorter than declared, is a [FrameTruncatedException] (ADR-0073) — a bare
 * `readInt()` could not tell the two apart and reported a truncated prefix as a clean exit.
 */
private fun readPayload(input: InputStream): DataInputStream? {
    // No buffering wrapper here: a BufferedInputStream created per call would swallow
    // bytes that belong to the next frame.
    val stream = if (input is DataInputStream) input else DataInputStream(input)
    val first = stream.read()
    if (first < 0) return null // clean end of stream: the peer closed before a new frame
    val rest = ByteArray(3)
    try {
        stream.readFully(rest)
    } catch (eof: EOFException) {
        throw FrameTruncatedException(CoreText.format("core.protocol.framePrefixTruncated"))
    }
    val length = checkedLength(
        ((first and 0xFF) shl 24) or
            ((rest[0].toInt() and 0xFF) shl 16) or
            ((rest[1].toInt() and 0xFF) shl 8) or
            (rest[2].toInt() and 0xFF)
    )
    val payload = ByteArray(length)
    try {
        stream.readFully(payload)
    } catch (eof: EOFException) {
        throw FrameTruncatedException(CoreText.format("core.protocol.frameTruncated", length))
    }
    return DataInputStream(payload.inputStream())
}

/** Rejects a declared frame length before allocating it; oversize keeps its own exception type. */
private fun checkedLength(length: Int): Int {
    if (length < 0) throw ProtocolException(CoreText.format("core.protocol.frameLengthInvalid", length, MAX_FRAME_BYTES))
    if (length > MAX_FRAME_BYTES) {
        throw FrameTooLargeException(CoreText.format("core.protocol.frameLengthInvalid", length, MAX_FRAME_BYTES))
    }
    return length
}

/**
 * The response body, shared by [Frames.readResponse] and [Frames.readChildFrame].
 *
 * At file level rather than inside one of the two objects because both directions' readers
 * need it, and duplicating it would be the one copy that drifts when the layout gains a field.
 */
private fun readResponseBody(source: DataInputStream): EvalResponse {
    val requestId = source.readLong()
    val status = ResponseStatus.fromCode(source.readByte())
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
    return EvalResponse(requestId, status, value, valueType, diagnostics)
}

private fun DataInputStream.readString(): String? {
    val size = readInt()
    if (size < 0) return null
    if (size > MAX_FRAME_BYTES) throw ProtocolException(CoreText.format("core.protocol.stringTooLong", size))
    val bytes = ByteArray(size)
    readFully(bytes)
    return String(bytes, Charsets.UTF_8)
}

/**
 * The writer half of [readString]: a length prefix in bytes, and `-1` for null.
 *
 * File level, like its reader, because both [Frames] and [HostFrames] write strings; the
 * two must agree about the null encoding or a request and a response stop meaning the same
 * thing by the same bytes.
 */
private fun DataOutputStream.writeString(value: String?) {
    if (value == null) {
        writeInt(-1)
        return
    }
    val bytes = value.toByteArray(Charsets.UTF_8)
    writeInt(bytes.size)
    write(bytes)
}

/**
 * Writes one length-prefixed frame, whatever its body.
 *
 * File level for the same reason [readResponseBody] is: [Frames] and [HostFrames] each write
 * their own frames, and the length prefix is the one part neither may get subtly different.
 */
private fun writeFrame(out: OutputStream, body: (DataOutputStream) -> Unit) {
    val buffer = ByteArrayOutputStream()
    val sink = DataOutputStream(buffer)
    body(sink)
    sink.flush()
    val payload = buffer.toByteArray()
    if (payload.size > MAX_FRAME_BYTES) {
        throw FrameTooLargeException(CoreText.format("core.protocol.frameTooLarge", payload.size, MAX_FRAME_BYTES))
    }
    DataOutputStream(out).apply {
        writeInt(payload.size)
        write(payload)
        flush()
    }
}

/**
 * The frames the execution host writes back (ADR-0046): output chunks, input requests, and
 * the terminating response.
 *
 * They live here rather than in [Frames] so each direction has one home, and so neither
 * object grows into a god object as the protocol gains frame kinds.
 */
object HostFrames {

    fun writeResponse(out: OutputStream, response: EvalResponse) {
        writeFrame(out) { sink ->
            sink.writeByte(TAG_RESPONSE)
            sink.writeLong(response.requestId)
            sink.writeByte(response.status.code.toInt())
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

    fun writeChunk(out: OutputStream, chunk: OutputChunk) {
        writeFrame(out) { sink ->
            sink.writeByte(TAG_OUTPUT)
            sink.writeLong(chunk.requestId)
            sink.writeByte(chunk.channel.code.toInt())
            sink.writeLong(chunk.seq)
            sink.writeString(chunk.text)
        }
    }

    fun writeReadRequest(out: OutputStream, request: ReadRequest) {
        writeFrame(out) { sink ->
            sink.writeByte(TAG_READ_REQUEST)
            sink.writeLong(request.requestId)
            sink.writeString(request.prompt)
        }
    }
}
