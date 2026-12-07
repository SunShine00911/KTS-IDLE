package ktsidle.app

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** Identity of a file on disk, cheap enough to take on every focus change (ADR-0025). */
data class FileStamp(val modifiedMillis: Long, val size: Long)

/** Whether a save could be committed by renaming over the target or had to overwrite it. */
data class SaveOutcome(val atomic: Boolean)

/** A file decoded strictly as UTF-8, plus the line ending it was written with (ADR-0038). */
data class LoadedScript(val text: String, val eol: ScriptFiles.Eol)

/** File handling for `.kts` scripts; UI-independent so it can be tested headless. */
object ScriptFiles {

    const val EXTENSION = "kts"
    private const val APP_NAME = "KTS IDLE"
    private const val UNTITLED = "未命名"

    /**
     * The file is not UTF-8. Thrown instead of letting the decoder replace bad bytes with
     * U+FFFD — a replacement is invisible on screen and becomes permanent on the next save
     * (ADR-0038). Only UTF-8 is supported; picking an encoding is a decision this build does
     * not make on the user's behalf.
     */
    class NotUtf8Exception(val file: File, cause: Throwable? = null) :
        Exception("${file.name} 不是 UTF-8（疑似 GBK/GB18030），本版只支持 UTF-8", cause)

    /** The line ending a file was written with. The buffer itself only ever holds `\n`. */
    enum class Eol(val separator: String) {
        LF("\n"),
        CRLF("\r\n");

        companion object {
            /**
             * What a brand-new document uses. LF, not the platform's convention: a `.kts` is
             * a source file that lives in git far more often than in Notepad, and keeping one
             * answer on every platform means a save never depends on where it ran.
             */
            val DEFAULT: Eol = LF

            /** CRLF anywhere means the file is a CRLF file; mixed files are saved as CRLF. */
            fun detect(raw: String): Eol = if (raw.contains("\r\n")) CRLF else LF
        }
    }

    /**
     * Reads [file] as UTF-8, normalises CRLF to `\n` for the buffer and reports the
     * convention it found. A leading BOM is dropped: it is an encoding marker, not content,
     * and one invisible character at the start of the buffer explains nothing.
     */
    fun load(file: File): LoadedScript {
        val bytes = file.readBytes()
        val decoded = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (invalid: CharacterCodingException) {
            throw NotUtf8Exception(file, invalid)
        }
        val raw = if (decoded.startsWith('\uFEFF')) decoded.substring(1) else decoded
        return LoadedScript(raw.replace("\r\n", "\n"), Eol.detect(raw))
    }

    /** The buffer's text for [file]; most callers want [load] because it also reports the EOL. */
    fun read(file: File): String = load(file).text

    /** Writes [source] with the given line ending, in LF terms (ticket 33). */
    fun write(file: File, source: String, eol: Eol = Eol.LF) =
        file.writeText(toDisk(source, eol), StandardCharsets.UTF_8)

    /** Converts a buffer's `\n` into the file's convention; never turns `\r\n` into `\r\r\n`. */
    fun toDisk(source: String, eol: Eol): String = when (eol) {
        Eol.LF -> source
        // The buffer holds no `\r`, so a plain replace is safe and also fixes a mixed file.
        Eol.CRLF -> source.replace("\n", eol.separator)
    }

    /**
     * Modification time plus size, or null when the file cannot be read.
     *
     * Deliberately not a content hash: this runs on every tab switch and every window focus,
     * and hashing would read the whole file — tolerable for a `.kts` on a local disk, not on
     * a network share.
     */
    fun stamp(file: File): FileStamp? = try {
        val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
        FileStamp(attributes.lastModifiedTime().toMillis(), attributes.size())
    } catch (missing: java.io.IOException) {
        null
    }

    /**
     * Writes through a sibling temp file and renames it over the target, so a failed or
     * interrupted save leaves the old contents intact (ticket 10).
     *
     * The plain-write fallback exists for **one** reason: a filesystem that cannot rename
     * atomically. A locked target is not that reason — renaming over a file another process
     * holds open fails on Windows, and silently rewriting it in place would be a way to
     * produce a half-written script. That case throws, and the caller says so.
     */
    fun writeAtomically(file: File, source: String, eol: Eol = Eol.LF): SaveOutcome {
        val target = file.absoluteFile
        val parent = target.parentFile ?: throw IOException("${target.path} 没有父目录")
        if (!parent.isDirectory) throw IOException("目录不存在：${parent.path}")
        val temp = File(parent, "${target.name}.tmp-" + UUID.randomUUID().toString().take(8))
        try {
            temp.writeText(toDisk(source, eol), StandardCharsets.UTF_8)
            return try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
                SaveOutcome(atomic = true)
            } catch (unsupported: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                SaveOutcome(atomic = false)
            }
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    /** `Save Copy As`: same safety, different file; the caller keeps its binding. */
    fun writeCopy(file: File, source: String, eol: Eol = Eol.LF): SaveOutcome =
        writeAtomically(file, source, eol)

    /** `demo` becomes `demo.kts`; `notes.txt` and `demo.kts` keep their names. */
    fun withKtsExtension(file: File): File =
        if (file.name.contains('.')) file else File(file.parentFile, "${file.name}.$EXTENSION")

    fun title(file: File?, dirty: Boolean): String {
        val name = file?.name ?: UNTITLED
        val marker = if (dirty) "* " else ""
        return "$marker$name — $APP_NAME"
    }
}
