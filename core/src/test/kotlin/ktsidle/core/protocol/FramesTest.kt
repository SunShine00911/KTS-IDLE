package ktsidle.core.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import ktsidle.core.DiagnosticSeverity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Frame codec for the execution-process protocol (ADR-0023, ticket 01).
 *
 * The wire format is fixed here on purpose: both sides are written by hand, so the only
 * thing keeping them compatible is this test. Strings are length-prefixed UTF-8 rather
 * than `writeUTF` because `writeUTF` caps at 64 KB and would silently truncate a script
 * that prints a large result.
 */
class FramesTest {

    private fun encode(block: (ByteArrayOutputStream) -> Unit): ByteArray =
        ByteArrayOutputStream().also(block).toByteArray()

    private fun response(
        stdout: String = "",
        stderr: String = "",
        value: String? = null,
        valueType: String? = null,
        diagnostics: List<WireDiagnostic> = emptyList(),
        status: ResponseStatus = ResponseStatus.Ok,
        requestId: Long = 7
    ) = EvalResponse(requestId, status, stdout, stderr, value, valueType, diagnostics)

    @Test
    fun `response round-trips through a frame`() {
        val original = response(
            stdout = "hello\n",
            stderr = "warn\n",
            value = "42",
            valueType = "kotlin.Int",
            diagnostics = listOf(WireDiagnostic("boom", DiagnosticSeverity.Error, null, 3, 9, emptyList()))
        )

        val bytes = encode { Frames.writeResponse(it, original) }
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
            Frames.writeResponse(it, response(status = ResponseStatus.Error, diagnostics = listOf(diagnostic)))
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

        val decodedNull = Frames.readResponse(ByteArrayInputStream(encode { Frames.writeResponse(it, nullValue) }))
        val decodedEmpty = Frames.readResponse(ByteArrayInputStream(encode { Frames.writeResponse(it, emptyValue) }))

        assertNull(decodedNull!!.value)
        assertNull(decodedNull.valueType)
        assertEquals("", decodedEmpty!!.value)
        assertEquals("", decodedEmpty.valueType)
        assertNotEquals(decodedNull.value, decodedEmpty.value)
    }

    @Test
    fun `two megabyte output survives the frame`() {
        // Above the 64 KB limit of DataOutputStream.writeUTF, which is why the codec does
        // its own length prefixing.
        val big = buildString {
            while (length < 2 * 1024 * 1024) append("line ").append(length).append('\n')
        }

        val bytes = encode { Frames.writeResponse(it, response(stdout = big)) }
        val decoded = Frames.readResponse(ByteArrayInputStream(bytes))

        assertEquals(big.length, decoded!!.stdout.length)
        assertEquals(big, decoded.stdout)
    }

    @Test
    fun `text with newlines and surrogate pairs survives`() {
        val tricky = "第一行\n第二行\r\n🙂 emoji and 汉字\t\u0000 tail"
        val bytes = encode { Frames.writeResponse(it, response(stdout = tricky, value = tricky)) }
        val decoded = Frames.readResponse(ByteArrayInputStream(bytes))

        assertEquals(tricky, decoded!!.stdout)
        assertEquals(tricky, decoded.value)
    }

    @Test
    fun `frame length prefix matches the payload`() {
        val bytes = encode { Frames.writeResponse(it, response(stdout = "abc")) }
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

        listOf(execute, evaluate, reset, check).forEach { request ->
            val bytes = encode { Frames.writeRequest(it, request) }
            assertEquals(request, Frames.readRequest(ByteArrayInputStream(bytes)))
        }
    }

    /**
     * The version is what turns a stale child into a startup error instead of two processes
     * misreading each other's frames. Ticket 13 added a request kind; ticket 31 added the
     * standard input to every non-reset request, so it moved again.
     */
    @Test
    fun `protocol version is the one the request kinds were defined against`() {
        assertEquals(5, PROTOCOL_VERSION)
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
    }

    @Test
    fun `truncated frame is a protocol error, not a silent stop`() {
        val bytes = encode { Frames.writeResponse(it, response(stdout = "hello world")) }
        val truncated = bytes.copyOf(bytes.size - 4)

        assertThrows(EOFException::class.java) {
            Frames.readResponse(ByteArrayInputStream(truncated))
        }
    }

    @Test
    fun `a frame longer than the cap is rejected before allocating`() {
        val header = byteArrayOf(0x7F, 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())

        val failure = assertThrows(ProtocolException::class.java) {
            Frames.readResponse(ByteArrayInputStream(header))
        }
        assertTrue("上限" in failure.message.orEmpty() || "limit" in failure.message.orEmpty())
    }
}
