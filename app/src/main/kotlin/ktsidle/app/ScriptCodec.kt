package ktsidle.app

import java.io.File
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * The bytes are not text this build can decode. Thrown instead of letting the decoder replace
 * bad bytes with U+FFFD — a replacement is invisible on screen and becomes permanent on the
 * next save (ADR-0038).
 *
 * [detail] says what the bytes look like, because the failure is not always the decoder's:
 * UTF-16 written without a BOM and containing only ASCII is *valid* UTF-8 byte by byte, and only
 * the NUL after every character gives it away.
 *
 * [fallback] is the encoding that *would* decode this file, when there is one. Detection never
 * takes it on the user's behalf: the next save writes back with the tab's encoding, so picking
 * one is a question, and the window asks it (ADR-0055).
 */
class UndecodableException(
    val file: File,
    val detail: String,
    cause: Throwable? = null,
    val fallback: ScriptEncoding? = null
) : Exception("${file.name}：$detail", cause)

/**
 * The buffer holds a character [encoding] cannot write. Saving is refused rather than
 * substituting `?`: GB18030 covers every BMP character and every supplementary one, so in
 * practice this can only be a lone surrogate — a fuse against silent loss, not a path the UI
 * has to handle.
 */
class UnencodableException(
    val encoding: ScriptEncoding,
    val codePoint: Int,
    cause: Throwable? = null
) : Exception("${encoding.label} 编不出 U+%04X，保存已取消".format(codePoint), cause)

/**
 * Text in, bytes out — the half of file handling that knows about BOMs and encodings, split
 * from [ScriptFiles] so that "where does this byte sequence start" and "what does this code
 * point mean" are answerable separately (ADR-0051's rule for collaborators, applied to files).
 *
 * Everything here is strict on purpose. [CharsetDecoder] and [CharsetEncoder] are configured
 * with `REPORT` in both directions, because the lenient default (replace with U+FFFD / `?`)
 * turns an unreadable file into a silently rewritten one.
 */
object ScriptCodec {

    /**
     * Reads [bytes] under [encoding], or under whatever they say when that is null.
     *
     * A leading BOM decides without asking; otherwise strict UTF-8 is tried first, because that
     * is what nearly every file is. A file that fails UTF-8 but decodes as GB18030 is *not*
     * opened silently: the exception carries it as [UndecodableException.fallback] and the
     * caller asks (ADR-0055). A BOM is dropped from the text — one invisible character at the
     * start of the buffer explains nothing — and remembered as [LoadedScript.encoding] so the
     * save puts it back.
     */
    fun load(file: File, encoding: ScriptEncoding? = null): LoadedScript {
        val bytes = file.readBytes()
        return if (encoding == null) probe(file, bytes) else decode(file, bytes, encoding)
    }

    /** The bytes for [source]: the file's line endings, then its encoding, then its BOM. */
    fun bytesFor(source: String, eol: ScriptFiles.Eol, encoding: ScriptEncoding): ByteArray {
        val text = ScriptFiles.toDisk(source, eol)
        val encoder = encoding.charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val body = try {
            encoder.encode(CharBuffer.wrap(text))
        } catch (invalid: CharacterCodingException) {
            throw UnencodableException(encoding, firstUnencodable(text, encoding), invalid)
        }
        val bytes = ByteArray(body.remaining())
        body.get(bytes)
        return encoding.bom + bytes
    }

    /** ADR-0055 的顺序：BOM 是硬证据 → 严格 UTF-8 → 含 U+0000 拒 → GB18030 交给调用方去问。 */
    private fun probe(file: File, bytes: ByteArray): LoadedScript {
        val marked = ScriptEncoding.bomOf(bytes)
        if (marked == ScriptEncoding.UTF16LE || marked == ScriptEncoding.UTF16BE) {
            return decode(file, bytes, marked)
        }
        val utf8 = tryDecode(stripBom(bytes, marked), ScriptEncoding.UTF8)
        if (utf8 != null) {
            return checked(file, utf8, if (marked == null) ScriptEncoding.UTF8 else ScriptEncoding.UTF8_BOM)
        }
        return refuse(file, bytes, marked)
    }

    /** UTF-8 said no. Offer GB18030 when it decodes, and refuse outright when it does not. */
    private fun refuse(file: File, bytes: ByteArray, marked: ScriptEncoding?): LoadedScript {
        if (marked != null) throw UndecodableException(file, "BOM 之后不是 UTF-8")
        val fallback = ScriptEncoding.GB18030.takeIf { candidate -> tryDecode(bytes, candidate) != null }
        throw UndecodableException(
            file,
            if (fallback == null) "不是 UTF-8，也不是 GBK/GB18030" else "不是 UTF-8（疑似 GBK/GB18030）",
            fallback = fallback
        )
    }

    /** One encoding, taken as the answer: what the reopen menu and the tab's own reads use. */
    private fun decode(file: File, bytes: ByteArray, encoding: ScriptEncoding): LoadedScript {
        val text = tryDecode(stripBom(bytes, encoding), encoding)
            ?: throw UndecodableException(file, "无法按 ${encoding.label} 解码")
        return checked(file, text, encoding)
    }

    /**
     * A decoded text that contains U+0000 is not a script: Kotlin source never holds one, so it
     * is evidence the bytes are UTF-16 without a BOM (`v\0a\0…` passes every UTF-8 test) or
     * UTF-32. Checked after every decode, not just the UTF-8 one (ADR-0038, ADR-0055).
     */
    private fun checked(file: File, text: String, encoding: ScriptEncoding): LoadedScript {
        if (text.indexOf('\u0000') >= 0) {
            throw UndecodableException(file, "内容含 U+0000，疑似 UTF-16（无 BOM）")
        }
        val eol = ScriptFiles.Eol.detect(text)
        return LoadedScript(text.replace("\r\n", "\n"), eol, hasMixedEol(text), encoding)
    }

    /**
     * The decoder's answer, with "this encoding is wrong" spelled as null. The failure is
     * expected here — probing means trying encodings until one works — so it is not carried
     * anywhere; the caller has the bytes and the encoding it tried.
     */
    private fun tryDecode(bytes: ByteArray, encoding: ScriptEncoding): String? = try {
        encoding.charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (expected: CharacterCodingException) {
        null
    }

    /** The bytes without the mark the encoding announced, so the buffer never holds U+FEFF. */
    private fun stripBom(bytes: ByteArray, encoding: ScriptEncoding?): ByteArray =
        if (encoding == null || !bytes.beginsWith(encoding.bom)) bytes
        else bytes.copyOfRange(encoding.bom.size, bytes.size)

    /**
     * Whether the file used more than one line-ending convention: a CRLF and an LF that is not
     * part of one, a lone CR, or a lone CR next to an LF. Both conventions are normalised to
     * `\n` on load, so without this check the mixed origin is unknowable later (ADR-0038).
     */
    private fun hasMixedEol(raw: String): Boolean {
        var crlf = false
        var bareLf = false
        var bareCr = false
        var index = 0
        while (index < raw.length) {
            when (raw[index]) {
                '\r' -> if (index + 1 < raw.length && raw[index + 1] == '\n') crlf = true else bareCr = true
                '\n' -> if (index == 0 || raw[index - 1] != '\r') bareLf = true
            }
            index++
        }
        val conventions = listOf(crlf, bareLf, bareCr).count { it }
        return conventions > 1
    }

    /** The code point the encoder refuses first, so the message can name it. */
    private fun firstUnencodable(text: String, encoding: ScriptEncoding): Int {
        val encoder = encoding.charset.newEncoder()
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            if (!encoder.canEncode(String(Character.toChars(codePoint)))) return codePoint
            index += Character.charCount(codePoint)
        }
        return -1
    }
}
