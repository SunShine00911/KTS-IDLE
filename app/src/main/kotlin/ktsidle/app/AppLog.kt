package ktsidle.app

import ktsidle.app.i18n.UiText
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Where a start that never produced a window leaves a trace (ADR-0041).
 *
 * The Windows launcher runs the window with `start javaw`, so stderr goes nowhere. A missing
 * class, a port another process holds, an exception on the event thread — all of them look
 * identical from the outside: no window, no message, nothing to send anyone.
 *
 * After [install], everything written to `System.err` is teed into `~/.kts-idle/logs/app.log`
 * as well. That one redirect covers the session's own diagnostics (it logs through
 * `ktsidle.core.Log`), the execution process's stderr and swing's default stack printing,
 * without every call site knowing that a file exists.
 */
object AppLog {

    private const val FILE_NAME = "app.log"
    private const val MAX_BYTES = 2L * 1024 * 1024
    private const val MAX_FRAMES = 20
    private const val MAX_CAUSES = 4

    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")

    @Volatile
    private var target: File? = null

    @Volatile
    private var sink: PrintStream? = null

    /** Absolute path of the log in use, or null when it could not be created. */
    val location: File? get() = target

    /**
     * Creates the log and, unless [redirectStderr] is false, tees stderr into it.
     *
     * Idempotent: the first successful call wins, so a second start-up path (or a test)
     * cannot silently swap the file. A failure here is reported on stderr and ignored — a
     * program that cannot open its log still has to try to run.
     */
    fun install(home: File = File(System.getProperty("user.home")), redirectStderr: Boolean = true): File? {
        target?.let { return it }
        val directory = File(home, ".kts-idle/logs")
        val file = File(directory, FILE_NAME)
        val opened = runCatching {
            if (!directory.isDirectory && !directory.mkdirs()) {
                error("cannot create ${directory.path}")
            }
            rotate(file)
            PrintStream(FileOutputStream(file, true), true, "UTF-8")
        }.getOrNull()
        if (opened == null) {
            System.err.println(UiText.current.format("appLog.cannotCreate", file.path))
            return null
        }
        target = file
        sink = opened
        if (redirectStderr) System.setErr(PrintStream(Tee(System.err, opened), true, "UTF-8"))
        write(UiText.current["appLog.started"])
        return file
    }

    /** One timestamped line. Silent when no log could be opened. */
    fun write(message: String) {
        sink?.println("${LocalDateTime.now().format(stamp)} $message")
    }

    /** A failure with its cause chain and a bounded stack, which is what a bug report needs. */
    fun report(context: String, error: Throwable) {
        write("$context: ${error::class.java.name}: ${error.message}")
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < MAX_CAUSES) {
            current.stackTrace.take(MAX_FRAMES).forEach { frame -> write("    at $frame") }
            val cause: Throwable? = current.cause
            if (cause != null && cause !== current) write("  caused by:")
            current = if (cause === current) null else cause
            depth++
        }
    }

    /**
     * Logs anything that escapes a thread. Without this the handler is the JVM's, which
     * prints to stderr — the stream `javaw` discards.
     */
    fun installUncaughtHandler() {
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            report("uncaught in ${thread.name}", error)
            System.err.print("[kts-idle] uncaught in ${thread.name}: ")
            error.printStackTrace(System.err)
        }
    }

    /**
     * Releases the file and lets a later [install] open a new one. Exists because a handle
     * left open on Windows makes the directory impossible to delete — a test that logs into
     * a temporary home could not clean up, and neither could a future "reset logs" action.
     */
    internal fun close() {
        sink?.flush()
        sink?.close()
        sink = null
        target = null
    }

    private fun rotate(file: File) {
        if (!file.isFile || file.length() < MAX_BYTES) return
        Files.move(
            file.toPath(),
            File(file.parentFile, "$FILE_NAME.1").toPath(),
            StandardCopyOption.REPLACE_EXISTING
        )
    }

    /** Writes to both, tolerating a closed console: losing stderr must not lose the file. */
    private class Tee(private val first: OutputStream, private val second: OutputStream) : OutputStream() {
        override fun write(byte: Int) {
            runCatching { first.write(byte) }
            runCatching { second.write(byte) }
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            runCatching { first.write(bytes, offset, length) }
            runCatching { second.write(bytes, offset, length) }
        }

        override fun flush() {
            runCatching { first.flush() }
            runCatching { second.flush() }
        }

        // Closing would take the JVM's own stderr with it; flushing is the only exit duty.
        override fun close() = flush()
    }
}
