package ktsidle.app

import java.io.File
import java.io.IOException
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

/** File handling for `.kts` scripts; UI-independent so it can be tested headless. */
object ScriptFiles {

    const val EXTENSION = "kts"
    private const val APP_NAME = "KTS IDLE"
    private const val UNTITLED = "未命名"

    fun read(file: File): String = file.readText(StandardCharsets.UTF_8)

    fun write(file: File, source: String) = file.writeText(source, StandardCharsets.UTF_8)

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
    fun writeAtomically(file: File, source: String): SaveOutcome {
        val target = file.absoluteFile
        val parent = target.parentFile ?: throw IOException("${target.path} 没有父目录")
        if (!parent.isDirectory) throw IOException("目录不存在：${parent.path}")
        val temp = File(parent, "${target.name}.tmp-" + UUID.randomUUID().toString().take(8))
        try {
            temp.writeText(source, StandardCharsets.UTF_8)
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
    fun writeCopy(file: File, source: String): SaveOutcome = writeAtomically(file, source)

    /** `demo` becomes `demo.kts`; `notes.txt` and `demo.kts` keep their names. */
    fun withKtsExtension(file: File): File =
        if (file.name.contains('.')) file else File(file.parentFile, "${file.name}.$EXTENSION")

    fun title(file: File?, dirty: Boolean): String {
        val name = file?.name ?: UNTITLED
        val marker = if (dirty) "* " else ""
        return "$marker$name — $APP_NAME"
    }
}
