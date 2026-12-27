package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** Identity of a file on disk, cheap enough to take on every focus change (ADR-0025). */
data class FileStamp(val modifiedMillis: Long, val size: Long)

/** Whether a save could be committed by renaming over the target or had to overwrite it. */
data class SaveOutcome(val atomic: Boolean)

/**
 * A file decoded under the encoding it was written with, plus its line-ending convention
 * (ADR-0038, ADR-0055).
 *
 * [mixedEol] is true when the file used both conventions. It is reported rather than
 * silently resolved because saving normalises the whole file: the status bar is the only
 * place the user can learn that a save will show up as every line in `git diff`.
 */
data class LoadedScript(
    val text: String,
    val eol: ScriptFiles.Eol,
    val mixedEol: Boolean = false,
    val encoding: ScriptEncoding = ScriptEncoding.UTF8,
    /** The file's stamp taken around the read, so the next check compares against these bytes. */
    val stamp: FileStamp? = null
)

/** File handling for `.kts` scripts; UI-independent so it can be tested headless. */
object ScriptFiles {

    const val EXTENSION = "kts"
    private const val APP_NAME = "KTS IDLE"
    private const val TEMP_INFIX = ".tmp-"
    private const val TEMP_SUFFIX_LENGTH = 8

    /**
     * How long a sibling temp file must have been untouched before it counts as residue of an
     * interrupted save (ADR-0061). A save in another process takes milliseconds, so a minute
     * never sweeps a temp that is still being written.
     */
    const val STALE_TEMP_MS = 60_000L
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
     * Reads [file] under [encoding], or under whatever its bytes say when that is null.
     * The bytes never reach this object: [ScriptCodec] owns that half.
     */
    fun load(
        file: File,
        encoding: ScriptEncoding? = null,
        text: AppText = UiText.current
    ): LoadedScript = ScriptCodec.load(file, encoding, text)

    /** The buffer's text for [file]; most callers want [load] because it also reports the EOL. */
    fun read(file: File, text: AppText = UiText.current): String = load(file, text = text).text

    /** Writes [source] with the given line ending and encoding, in LF terms (ticket 33). */
    fun write(
        file: File,
        source: String,
        eol: Eol = Eol.LF,
        encoding: ScriptEncoding = ScriptEncoding.UTF8,
        text: AppText = UiText.current
    ) = file.writeBytes(ScriptCodec.bytesFor(source, eol, encoding, text))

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
    fun writeAtomically(
        file: File,
        source: String,
        eol: Eol = Eol.LF,
        encoding: ScriptEncoding = ScriptEncoding.UTF8,
        text: AppText = UiText.current
    ): SaveOutcome {
        val target = file.absoluteFile
        val parent = target.parentFile ?: throw IOException(text.format("files.noParent", target.path))
        if (!parent.isDirectory) throw IOException(text.format("files.dirMissing", parent.path))
        sweepTemps(parent, targetName = target.name)
        val temp = File(parent, "${target.name}$TEMP_INFIX" + UUID.randomUUID().toString().take(TEMP_SUFFIX_LENGTH))
        try {
            // Encoded before the temp file exists too: a character the encoding cannot hold
            // must leave no file behind at all (ADR-0055).
            temp.writeBytes(ScriptCodec.bytesFor(source, eol, encoding, text))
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
            // A temp that survives the rename is residue of a failed save; leaving it behind
            // without a word would hide the failure to clean up (ADR-0071).
            if (temp.exists() && !temp.delete()) {
                AppLog.write("[files] could not delete temp file ${temp.path}")
            }
        }
    }

    /**
     * Removes temp files left by a save that never renamed (process killed, disk pulled).
     *
     * [targetName] limits the sweep to that target's own `<name>.tmp-xxxxxxxx` siblings;
     * without it every temp-shaped file in [directory] is a candidate, which is only for a
     * directory this process owns (the scratch directory at startup, [minAgeMs] = 0).
     * Files newer than [minAgeMs] are left alone so an in-flight save is never disturbed.
     */
    fun sweepTemps(directory: File, minAgeMs: Long = STALE_TEMP_MS, targetName: String? = null): Int {
        val cutoff = System.currentTimeMillis() - minAgeMs
        val prefix = targetName?.let { "$it$TEMP_INFIX" }
        val stale = directory.listFiles().orEmpty().filter { file ->
            file.isFile && isTempFile(file.name, prefix) && file.lastModified() <= cutoff
        }
        return stale.count { file ->
            if (file.delete()) return@count true
            // A file that vanished on its own is not a failed cleanup; one that is still
            // there after a refused delete is, and must not be silent (ADR-0071).
            if (file.exists()) AppLog.write("[files] could not delete temp file ${file.path}")
            false
        }
    }

    private fun isTempFile(name: String, prefix: String?): Boolean {
        if (prefix != null && !name.startsWith(prefix)) return false
        val tail = if (prefix != null) name.removePrefix(prefix) else name.substringAfterLast(TEMP_INFIX, "")
        return tail.length == TEMP_SUFFIX_LENGTH && tail.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
    }

    /** `demo` becomes `demo.kts`; `notes.txt` and `demo.kts` keep their names. */
    fun withKtsExtension(file: File): File =
        if (file.name.contains('.')) file else File(file.parentFile, "${file.name}.$EXTENSION")

    fun title(file: File?, dirty: Boolean, text: AppText = UiText.current): String {
        val name = file?.name ?: text["files.untitledName"]
        val marker = if (dirty) "* " else ""
        return "$marker$name — $APP_NAME"
    }
}
