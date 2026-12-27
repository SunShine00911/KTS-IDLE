package ktsidle.core.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import ktsidle.core.DiagnosticSeverity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * Frame codec for the execution-process protocol (ADR-0023, ADR-0046).
 *
 * The wire format is fixed here on purpose: both sides are written by hand, so the only
 * thing keeping them compatible is this test. Strings are length-prefixed UTF-8 rather
 * than `writeUTF` because `writeUTF` caps at 64 KB and would silently truncate a script
 * that prints a large result.
 *
 * Since v6 the child speaks more than once per request: output chunks arrive while the run
 * is going, and the response is only the terminating frame. Every child → parent frame
 * therefore starts with a one-byte type tag, and this test pins both the tag and the bodies.
 */
class FramesTest {

    private fun encode(block: (ByteArrayOutputStream) -> Unit): ByteArray =
        ByteArrayOutputStream().also(block).toByteArray()

    private fun response(
        value: String? = null,
        valueType: String? = null,
        diagnostics: List<WireDiagnostic> = emptyList(),
        status: ResponseStatus = ResponseStatus.Ok,
        requestId: Long = 7
    ) = EvalResponse(requestId, status, value, valueType, diagnostics)

    @Test
    fun `response round-trips through a frame`() {
        val original = response(
            value = "42",
            valueType = "kotlin.Int",
            diagnostics = listOf(WireDiagnostic("boom", DiagnosticSeverity.Error, null, 3, 9, emptyList()))
        )

        val bytes = encode { HostFrames.writeResponse(it, original) }
        val decoded = Frames.readResponse(ByteArrayInputStream(bytes))

        assertEquals(original, decoded)
    }

    /**
     * Ticket 04: a runtime failure crosses the process boundary as type + frames, and the
     * document path rides with it. If any of these fields silently dropped, the console in
     * the parent process would lose the very thing that makes the error navigable.
     */
    @Test
    fun `diagnostic frames and document path survive the frame`() {
        val diagnostic = WireDiagnostic(
            message = "IllegalStateException: kaboom",
            severity = DiagnosticSeverity.Warning,
            path = "D:/scripts/demo.kts",
            line = 4,
            column = null,
            frames = listOf(
                WireFrame("Line_0_main", "boom", "Line_0.main.kts", 1, isUserCode = true),
                WireFrame("org.apache.commons.lang3.StringUtils", "reverse", "StringUtils.java", 12, isUserCode = false)
            )
        )

        val bytes = encode {
            HostFrames.writeResponse(it, response(status = ResponseStatus.Error, diagnostics = listOf(diagnostic)))
        }
        val decoded = Frames.readResponse(ByteArrayInputStream(bytes))!!.diagnostics.single()

        assertEquals(diagnostic, decoded)
        assertEquals(DiagnosticSeverity.Warning, decoded.severity, "the severity code must not collapse to the default")
        assertEquals("D:/scripts/demo.kts", decoded.path)
        assertNull(decoded.column)
    }

    @Test
    fun `request carries the document path it came from`() {
        val request = EvalRequest(RequestKind.ExecuteScript, 9, "println(1)", path = "/tmp/a.kts")

        val decoded = Frames.readRequest(ByteArrayInputStream(encode { Frames.writeRequest(it, request) }))

        assertEquals(request, decoded)
        assertNull(EvalRequest(RequestKind.Reset, 1, null).path)
    }

    @Test
    fun `null and empty strings stay distinct`() {
        val nullValue = response(value = null, valueType = null)
        val emptyValue = response(value = "", valueType = "")

        val decodedNull = Frames.readResponse(ByteArrayInputStream(encode { HostFrames.writeResponse(it, nullValue) }))
        val decodedEmpty = Frames.readResponse(ByteArrayInputStream(encode { HostFrames.writeResponse(it, emptyValue) }))

        assertNull(decodedNull!!.value)
        assertNull(decodedNull.valueType)
        assertEquals("", decodedEmpty!!.value)
        assertEquals("", decodedEmpty.valueType)
        assertNotEquals(decodedNull.value, decodedEmpty.value)
    }

    /**
     * ADR-0046: output no longer rides on the response, so the thing that has to survive a
     * frame is a chunk. Chunks are capped on the child side, but the codec must not add a
     * smaller ceiling of its own — the old 64 KB `writeUTF` limit is exactly what this
     * length-prefixed body exists to avoid.
     */
    @Test
    fun `a two megabyte chunk survives the frame`() {
        val big = buildString {
            while (length < 2 * 1024 * 1024) append("line ").append(length).append('\n')
        }
        val chunk = OutputChunk(requestId = 3, channel = OutputChannel.Stdout, seq = 11, text = big)

        val bytes = encode { HostFrames.writeChunk(it, chunk) }
        val decoded = Frames.readChildFrame(ByteArrayInputStream(bytes))

        val output = decoded as ChildFrame.Output
        assertEquals(chunk, output.chunk)
        assertEquals(big.length, output.chunk.text.length)
    }

    @Test
    fun `text with newlines and surrogate pairs survives`() {
        val tricky = "第一行\n第二行\r\n🙂 emoji and 汉字\t\u0000 tail"
        val bytes = encode { HostFrames.writeResponse(it, response(value = tricky)) }
        val decoded = Frames.readResponse(ByteArrayInputStream(bytes))

        assertEquals(tricky, decoded!!.value)

        val chunkBytes = encode {
            HostFrames.writeChunk(it, OutputChunk(1, OutputChannel.Stderr, 0, tricky))
        }
        val chunk = Frames.readChildFrame(ByteArrayInputStream(chunkBytes)) as ChildFrame.Output
        assertEquals(tricky, chunk.chunk.text)
    }

    /**
     * v6's frame sequence in miniature: a chunk, another chunk on the other stream, then the
     * answer. The parent's read loop depends on being able to tell them apart by the tag
     * alone — a response is not the only thing that can arrive first.
     */
    @Test
    fun `child frames keep their order and their stream labels`() {
        val bytes = ByteArrayOutputStream()
        HostFrames.writeChunk(bytes, OutputChunk(5, OutputChannel.Stdout, 0, "out\n"))
        HostFrames.writeChunk(bytes, OutputChunk(5, OutputChannel.Stderr, 1, "err\n"))
        HostFrames.writeResponse(bytes, response(requestId = 5))

        val input = ByteArrayInputStream(bytes.toByteArray())
        val first = Frames.readChildFrame(input) as ChildFrame.Output
        val second = Frames.readChildFrame(input) as ChildFrame.Output
        val third = Frames.readChildFrame(input) as ChildFrame.Answer

        assertEquals(OutputChannel.Stdout to 0L, first.chunk.channel to first.chunk.seq)
        assertEquals(OutputChannel.Stderr to 1L, second.chunk.channel to second.chunk.seq)
        assertEquals(5, third.response.requestId)
        assertNull(Frames.readChildFrame(input))
    }

    /**
     * A chunk is not a response. Code that knows the child has nothing else to say must not
     * silently swallow output it did not expect — that is the divergence v6 exists to end.
     */
    @Test
    fun `readResponse refuses a chunk instead of skipping it`() {
        val bytes = encode { HostFrames.writeChunk(it, OutputChunk(1, OutputChannel.Stdout, 0, "x")) }

        val failure = assertThrows(ProtocolException::class.java) {
            Frames.readResponse(ByteArrayInputStream(bytes))
        }
        assertTrue("响应" in failure.message.orEmpty(), failure.message.orEmpty())
    }

    @Test
    fun `an unknown child frame tag is a protocol error`() {
        // Length 1, tag 9: not a response and not a chunk.
        val bytes = byteArrayOf(0, 0, 0, 1, 9)

        assertThrows(ProtocolException::class.java) {
            Frames.readChildFrame(ByteArrayInputStream(bytes))
        }
    }

    @Test
    fun `parent frames carry requests and read replies in order on one stream`() {
        val bytes = ByteArrayOutputStream()
        Frames.writeRequest(bytes, EvalRequest(RequestKind.Evaluate, 12, "1 + 1", null, ""))
        Frames.writeReadResponse(bytes, ReadResponse(12, line = "hello", eof = false))
        Frames.writeRequest(bytes, EvalRequest(RequestKind.Reset, 13, null))

        val input = ByteArrayInputStream(bytes.toByteArray())
        val first = Frames.readParentFrame(input) as ParentFrame.Request
        val second = Frames.readParentFrame(input) as ParentFrame.ReadReply
        val third = Frames.readParentFrame(input) as ParentFrame.Request

        assertEquals(12, first.request.requestId)
        assertEquals(RequestKind.Evaluate, first.request.kind)
        assertEquals(ReadResponse(12, "hello", false), second.response)
        assertEquals(RequestKind.Reset, third.request.kind)
        assertNull(Frames.readParentFrame(input))
    }

    @Test
    fun `an unknown parent frame tag is a protocol error`() {
        // Length 1, tag 9: neither a request nor a read reply.
        val bytes = byteArrayOf(0, 0, 0, 1, 9)

        assertThrows(ProtocolException::class.java) {
            Frames.readParentFrame(ByteArrayInputStream(bytes))
        }
    }

    @Test
    fun `frame length prefix matches the payload`() {
        val bytes = encode { HostFrames.writeResponse(it, response(value = "abc")) }
        val declared = ((bytes[0].toInt() and 0xFF) shl 24) or
            ((bytes[1].toInt() and 0xFF) shl 16) or
            ((bytes[2].toInt() and 0xFF) shl 8) or
            (bytes[3].toInt() and 0xFF)

        assertEquals(bytes.size - 4, declared)
    }

    @Test
    fun `request round-trips for each kind`() {
        val execute = EvalRequest(RequestKind.ExecuteScript, 1, "println(1)")
        val evaluate = EvalRequest(RequestKind.Evaluate, 2, "1 + 1")
        val reset = EvalRequest(RequestKind.Reset, 3, null)
        // Ticket 13: Check reuses the ExecuteScript layout — a source and a document path.
        val check = EvalRequest(RequestKind.Check, 4, "val x: Int = 1", path = "/tmp/a.kts")
        // v6-01: both new kinds reuse the `source` slot, so their frames are the same shape.
        val complete = EvalRequest(RequestKind.Complete, 5, "p.x")
        val callTip = EvalRequest(RequestKind.CallTip, 6, "greet")

        listOf(execute, evaluate, reset, check, complete, callTip).forEach { request ->
            val bytes = encode { Frames.writeRequest(it, request) }
            assertEquals(request, Frames.readRequest(ByteArrayInputStream(bytes)))
        }
    }

    /** An old child must fail on an unknown kind, not guess at its layout. */
    @Test
    fun `an unknown request kind is a protocol error`() {
        val failure = assertThrows(ProtocolException::class.java) {
            RequestKind.fromCode(99)
        }
        assertTrue("未知的请求类型" in failure.message.orEmpty(), failure.message.orEmpty())
    }

    /**
     * The version is what turns a stale child into a startup error instead of two processes
     * misreading each other's frames. v7 added two request kinds; a v6 child would answer
     * `未知的请求类型` only after the user's first keystroke.
     */
    @Test
    fun `protocol version is the one the frame layouts were defined against`() {
        assertEquals(7, PROTOCOL_VERSION)
    }

    /** Ticket 31: a run carries the text its script may read from standard input. */
    @Test
    fun `request carries the standard input it was given`() {
        val request = EvalRequest(
            RequestKind.ExecuteScript,
            11,
            "println(readln())",
            path = "/tmp/in.kts",
            stdin = "3\n1 2 3\n"
        )

        val decoded = Frames.readRequest(ByteArrayInputStream(encode { Frames.writeRequest(it, request) }))

        assertEquals(request, decoded)
        assertEquals("3\n1 2 3\n", decoded?.stdin)
    }

    /** An empty standard input is the common case and must not become null. */
    @Test
    fun `a request without standard input decodes as an empty string`() {
        val request = EvalRequest(RequestKind.Evaluate, 12, "1 + 1")

        val decoded = Frames.readRequest(ByteArrayInputStream(encode { Frames.writeRequest(it, request) }))

        assertEquals("", decoded?.stdin)
    }

    @Test
    fun `every request kind has a distinct code`() {
        val codes = RequestKind.entries.map { it.code }

        assertEquals(codes.size, codes.toSet().size, "two kinds share a code: $codes")
        RequestKind.entries.forEach { assertEquals(it, RequestKind.fromCode(it.code)) }
    }

    @Test
    fun `hello carries the run context across the handshake`() {
        val hello = Hello("token-123", PROTOCOL_VERSION, "C:////proj////demo.kts", listOf("a", "b c"))
        val bytes = encode { Frames.writeHello(it, hello) }

        assertEquals(hello, Frames.readHello(ByteArrayInputStream(bytes)))
    }

    @Test
    fun `hello with a null path still round-trips its empty argument list`() {
        val hello = Hello("token-456", PROTOCOL_VERSION, null, emptyList())
        val bytes = encode { Frames.writeHello(it, hello) }

        val decoded = Frames.readHello(ByteArrayInputStream(bytes))
        assertEquals(null, decoded?.path)
        assertEquals(emptyList<String>(), decoded?.args)
    }

    @Test
    fun `clean end of stream returns null`() {
        assertNull(Frames.readRequest(ByteArrayInputStream(ByteArray(0))))
        assertNull(Frames.readResponse(ByteArrayInputStream(ByteArray(0))))
        assertNull(Frames.readChildFrame(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun `truncated frame is a protocol error, not a silent stop`() {
        val bytes = encode { HostFrames.writeResponse(it, response(value = "hello world")) }
        val truncated = bytes.copyOf(bytes.size - 4)

        val failure = assertThrows(FrameTruncatedException::class.java) {
            Frames.readResponse(ByteArrayInputStream(truncated))
        }
        assertTrue(
            "截断" in failure.message.orEmpty() || "truncated" in failure.message.orEmpty(),
            failure.message
        )
    }

    /** ADR-0073: a peer that closes 1–3 bytes into the length prefix is not a clean exit. */
    @ParameterizedTest
    @ValueSource(ints = [1, 2, 3])
    fun `a frame closed inside its length prefix is truncated, not a clean end`(prefixBytes: Int) {
        val bytes = encode { HostFrames.writeResponse(it, response(value = "hello world")) }

        val failure = assertThrows(FrameTruncatedException::class.java) {
            Frames.readResponse(ByteArrayInputStream(bytes.copyOf(prefixBytes)))
        }
        assertTrue(failure is ProtocolException, "a truncated prefix is a protocol error")
        assertTrue(
            "前缀" in failure.message.orEmpty() || "prefix" in failure.message.orEmpty(),
            failure.message
        )
    }

    @Test
    fun `a frame longer than the cap is rejected before allocating`() {
        val header = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())

        val failure = assertThrows(FrameTooLargeException::class.java) {
            Frames.readResponse(ByteArrayInputStream(header))
        }
        assertTrue("上限" in failure.message.orEmpty() || "limit" in failure.message.orEmpty())
    }

    @Test
    fun `a bad frame tag is a protocol error but not a size overflow`() {
        val bytes = byteArrayOf(0, 0, 0, 1, 0x7F)

        val failure = assertThrows(ProtocolException::class.java) {
            Frames.readChildFrame(ByteArrayInputStream(bytes))
        }
        assertTrue(failure !is FrameTooLargeException, "a wrong tag must not be reported as an oversized frame")
    }
}
