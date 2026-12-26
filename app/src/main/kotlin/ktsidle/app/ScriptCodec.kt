package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import java.io.File
import java.io.IOException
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
    val fallback: ScriptEncoding? = null,
    message: String = "${file.name}: $detail"
) : Exception(message, cause)

/**
 * The buffer holds a character [encoding] cannot write. Saving is refused rather than
 * substituting `?`: GB18030 covers every BMP character and every supplementary one, so in
 * practice this can only be a lone surrogate — a fuse against silent loss, not a path the UI
 * has to handle.
 */
class UnencodableException(
    val encoding: ScriptEncoding,
    val codePoint: Int,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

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
    fun load(
        file: File,
        encoding: ScriptEncoding? = null,
        text: AppText = UiText.current
    ): LoadedScript {
        // Stamp before and after the bytes are read. An editor/git write between the two is
        // a different version than the stamp would claim, and the next save would overwrite
        // it silently; a stable pair is what makes the loaded text and its stamp one snapshot.
        repeat(READ_ATTEMPTS) {
            val before = ScriptFiles.stamp(file)
            // Refuse before allocating: `readBytes` on a multi-gigabyte file is an OOM that no
            // caller can catch as a failure and keep running (ADR-0061).
            val size = file.length()
            if (size > MAX_SCRIPT_BYTES) {
                throw IOException(text.format("files.tooLarge", size, MAX_SCRIPT_BYTES))
            }
            val bytes = file.readBytes()
            val after = ScriptFiles.stamp(file)
            if (before != null && before == after) {
                val loaded = if (encoding == null) probe(file, bytes, text) else decode(file, bytes, encoding, text)
                return loaded.copy(stamp = after)
            }
        }
        throw IOException(text["files.changedWhileReading"])
    }

    private const val READ_ATTEMPTS = 3

    /** Upper bound for a script the window will open or a search will read. */
    private const val MAX_SCRIPT_BYTES = 32L * 1024 * 1024

    /** The bytes for [source]: the file's line endings, then its encoding, then its BOM. */
    fun bytesFor(
        source: String,
        eol: ScriptFiles.Eol,
        encoding: ScriptEncoding,
        labels: AppText = UiText.current
    ): ByteArray {
        val text = ScriptFiles.toDisk(source, eol)
        val encoder = encoding.charset.newEncoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val body = try {
            encoder.encode(CharBuffer.wrap(text))
        } catch (invalid: CharacterCodingException) {
            val first = firstUnencodable(text, encoding)
            throw UnencodableException(
                encoding,
                first,
                labels.format("codec.unencodable", encoding.label, "%04X".format(first)),
                invalid
            )
        }
        val bytes = ByteArray(body.remaining())
        body.get(bytes)
        return encoding.bom + bytes
    }

    /** ADR-0055 的顺序：BOM 是硬证据 → 严格 UTF-8 → 含 U+0000 拒 → GB18030 交给调用方去问。 */
    private fun probe(file: File, bytes: ByteArray, text: AppText): LoadedScript {
        val marked = ScriptEncoding.bomOf(bytes)
        if (marked == ScriptEncoding.UTF16LE || marked == ScriptEncoding.UTF16BE) {
            return decode(file, bytes, marked, text)
        }
        val utf8 = tryDecode(stripBom(bytes, marked), ScriptEncoding.UTF8)
        if (utf8 != null) {
            return checked(file, utf8, if (marked == null) ScriptEncoding.UTF8 else ScriptEncoding.UTF8_BOM, text)
        }
        return refuse(file, bytes, marked, text)
    }

    /** UTF-8 said no. Offer GB18030 when it decodes, and refuse outright when it does not. */
    private fun refuse(file: File, bytes: ByteArray, marked: ScriptEncoding?, text: AppText): LoadedScript {
        if (marked != null) throw undecodable(file, text["codec.bomNotUtf8"], text)
        val fallback = ScriptEncoding.GB18030.takeIf { candidate -> tryDecode(bytes, candidate) != null }
        throw undecodable(
            file,
            if (fallback == null) text["codec.notUtf8NorGb"] else text["codec.suspectGb"],
            text,
            fallback = fallback
        )
    }

    private fun undecodable(
        file: File,
        detail: String,
        text: AppText,
        fallback: ScriptEncoding? = null
    ): UndecodableException =
        UndecodableException(
            file,
            detail,
            fallback = fallback,
            message = text.format("codec.fileDetail", file.name, detail)
        )

    /** One encoding, taken as the answer: what the reopen menu and the tab's own reads use. */
    private fun decode(file: File, bytes: ByteArray, encoding: ScriptEncoding, locale: AppText): LoadedScript {
        requireUtf16Bom(file, bytes, encoding, locale)
        val decoded = tryDecode(stripBom(bytes, encoding), encoding)
            ?: throw undecodable(file, locale.format("codec.cannotDecode", encoding.label), locale)
        return checked(file, decoded, encoding, locale)
    }

    /**
     * UTF-16 is only supported with a BOM: without one, saving would invent a BOM and change
     * the bytes, and the opposite endianness would decode into NUL-free mojibake that a later
     * save would write back (ADR-0055, ADR-0066).
     */
    private fun requireUtf16Bom(file: File, bytes: ByteArray, encoding: ScriptEncoding, locale: AppText) {
        if (encoding != ScriptEncoding.UTF16LE && encoding != ScriptEncoding.UTF16BE) return
        val marked = ScriptEncoding.bomOf(bytes)
        if (marked == null) {
            throw undecodable(file, locale.format("codec.utf16NoBom", encoding.label), locale)
        }
        if (marked != encoding) {
            throw undecodable(file, locale.format("codec.bomMismatch", marked.label, encoding.label), locale)
        }
    }

    /**
     * A decoded text that contains U+0000 is not a script: Kotlin source never holds one, so it
     * is evidence the bytes are UTF-16 without a BOM (`v\0a\0…` passes every UTF-8 test) or
     * UTF-32. Checked after every decode, not just the UTF-8 one (ADR-0038, ADR-0055).
     */
    private fun checked(file: File, text: String, encoding: ScriptEncoding, locale: AppText): LoadedScript {
        if (text.indexOf('\u0000') >= 0) {
            throw undecodable(file, locale["codec.containsNul"], locale)
        }
        val eol = ScriptFiles.Eol.detect(text)
        // The buffer holds only `\n` (ADR-0038/0055): a bare CR would survive a CRLF save
        // untouched and break the "one save settles a mixed file" promise (ADR-0066).
        return LoadedScript(text.replace("\r\n", "\n").replace('\r', '\n'), eol, hasMixedEol(text), encoding)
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

    /**
     * The bytes without the mark the encoding announced, so the buffer never holds U+FEFF.
     *
     * Plain UTF-8 also strips a UTF-8 BOM: the bytes carry a mark, and leaving U+FEFF as the
     * first character would put an invisible character in the buffer. The tab's encoding
     * still records what the user chose — reopening a BOM file as plain UTF-8 saves it
     * without the mark — while the matching UTF-8 BOM entry remembers it.
     */
    private fun stripBom(bytes: ByteArray, encoding: ScriptEncoding?): ByteArray {
        val mark = when {
            encoding == null -> null
            encoding.hasBom && bytes.beginsWith(encoding.bom) -> encoding.bom
            encoding == ScriptEncoding.UTF8 && bytes.beginsWith(ScriptEncoding.UTF8_BOM.bom) ->
                ScriptEncoding.UTF8_BOM.bom
            else -> null
        } ?: return bytes
        return bytes.copyOfRange(mark.size, bytes.size)
    }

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
