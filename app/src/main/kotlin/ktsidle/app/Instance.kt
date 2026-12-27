package ktsidle.app

import ktsidle.app.i18n.UiText
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.charset.StandardCharsets.UTF_8
import java.time.LocalDateTime

/**
 * One running application per home (ADR-0034).
 *
 * ADR-0015 decided a single window; that held only inside one JVM. Two launches of the
 * bundle share `~/.kts-idle/temp.kts` (ADR-0032) and overwrite each other's script mid-run,
 * silently. The thing that breaks is the directory, not the window count, so the lock is
 * taken *on the directory* — the same shape Eclipse uses for a workspace, Chrome for a
 * profile. Whoever holds it is the instance; everyone else hands its request over and exits.
 *
 * `FileLock` rather than a pid file or a named mutex: it is plain JDK, and the kernel drops
 * it when the process dies. There is no stale-lock cleanup to get wrong — the file left on
 * disk is a receipt, not a claim, so a crash never costs the user a manual delete.
 *
 * The lock covers one byte at [LOCK_OFFSET], not the whole file, because Windows locks are
 * mandatory: a whole-file lock would make the note unreadable for the process that needs it
 * to say *who* is holding the home.
 */
internal class Instance private constructor(
    private val note: RandomAccessFile,
    private val lock: FileLock,
    private val server: ServerSocket,
    private val onCommand: (String) -> Unit
) : AutoCloseable {

    // Declared before the listener so the thread cannot read a half-built object; the same
    // ordering trap the menu bar hit in ADR-0031, with a thread instead of a field.
    @Volatile
    private var open = true

    init {
        Thread({ listen() }, LISTENER_NAME).apply {
            isDaemon = true
            start()
        }
    }

    private fun listen() {
        while (open) {
            val peer = try {
                server.accept()
            } catch (failure: IOException) {
                // `close()` shuts the mailbox down by closing the socket. Any other accept
                // failure leaves the holder alive but deaf, so it is logged and the loop
                // keeps serving instead of treating a transient RST as the shutdown signal
                // (ADR-0069).
                if (!open || server.isClosed) return
                AppLog.report("instance listener failed", failure)
                continue
            }
            try {
                peer.use { answer(it) }
            } catch (failure: IOException) {
                if (!open) return
                AppLog.report("instance reply failed", failure)
            }
        }
    }

    /**
     * One line in, one word out. An unknown command gets `NO` and goes no further, so a
     * stray connection (a port scanner, another program's probe) cannot make this window
     * do something the user did not ask for.
     */
    private fun answer(peer: Socket) {
        runCatching {
            peer.soTimeout = REPLY_TIMEOUT_MS
            val line = BufferedReader(InputStreamReader(peer.getInputStream(), UTF_8)).readLine() ?: return
            val known = line == RAISE || line.startsWith("$OPEN ")
            OutputStreamWriter(peer.getOutputStream(), UTF_8).apply {
                write(if (known) ACCEPTED else UNKNOWN)
                flush()
            }
            if (known) onCommand(line)
        }.onFailure { failure -> AppLog.report("instance request failed", failure) }
    }

    override fun close() {
        if (!open) return
        open = false
        runCatching { server.close() }
        runCatching { lock.release() }
        runCatching { note.close() }
    }

    /** Who is holding this home, as recorded on the lock file. */
    data class Holder(val pid: Long?, val host: String?, val since: String?, val port: Int?)

    companion object {

        const val LOCK_FILE = "instance.lock"

        /** Bring the window forward without opening anything. */
        const val RAISE = "RAISE"

        /** `OPEN <path>`: bring the window forward and open that script. */
        const val OPEN = "OPEN"

        /** The command that asks the holder to open [path]. */
        fun openCommand(path: String): String = "$OPEN $path"

        /**
         * The path in an `OPEN` command, or null for anything else. The path is the rest of
         * the line, spaces included — a script called `my notes.kts` has to survive the trip.
         */
        fun pathIn(command: String): String? =
            command.takeIf { it.startsWith("$OPEN ") }?.substring(OPEN.length + 1)

        private const val ACCEPTED = "OK"
        private const val UNKNOWN = "NO"
        private const val LISTENER_NAME = "kts-instance"
        private const val UNKNOWN_HOST = "?"

        /**
         * Bytes reserved for the note. The lock starts exactly here, so the two never meet —
         * and so a reader that only wants the note never touches the locked byte.
         */
        private const val NOTE_LIMIT = 1024
        private const val LOCK_OFFSET = 1024L
        private const val LOCK_SIZE = 1L

        private const val BACKLOG = 1
        private const val CONNECT_TIMEOUT_MS = 300
        private const val REPLY_TIMEOUT_MS = 1_500

        /**
         * Claims [home] for this process. Never throws: a home that cannot be locked at all
         * degrades to [Claim.Unavailable] and the caller decides — losing the guard is not
         * worth refusing to start, the same call [PrefsSettings] makes for settings.
         */
        fun own(home: File, onCommand: (String) -> Unit = {}): Claim {
            val directory = Scratch.directory(home)
            if (!directory.isDirectory && !directory.mkdirs()) {
                return Claim.Unavailable(UiText.current.format("instance.cannotCreateDir", directory.path))
            }
            val path = File(directory, LOCK_FILE)
            val note = try {
                RandomAccessFile(path, "rw")
            } catch (failure: IOException) {
                return Claim.Unavailable(UiText.current.format("instance.cannotOpenLock", path.path, failure.message))
            }
            return try {
                open(note, onCommand)?.let { Claim.Held(it) } ?: Claim.Taken
            } catch (failure: IOException) {
                Claim.Unavailable(UiText.current.format("instance.cannotLock", path.path, failure.message))
            }
        }

        /**
         * Sends [command] to whichever instance holds [home]. False when nobody is
         * listening, which is also what a crashed predecessor leaves behind: the lock is
         * gone but the note still names a dead port.
         */
        fun handOver(home: File, command: String): Boolean {
            val port = holder(home)?.port ?: return false
            return runCatching {
                Socket().use { peer ->
                    peer.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_TIMEOUT_MS)
                    peer.soTimeout = REPLY_TIMEOUT_MS
                    OutputStreamWriter(peer.getOutputStream(), UTF_8).apply {
                        write(command)
                        write("\n")
                        flush()
                    }
                    BufferedReader(InputStreamReader(peer.getInputStream(), UTF_8)).readLine() == ACCEPTED
                }
            }.onFailure { failure -> AppLog.report("instance hand-over failed", failure) }.getOrDefault(false)
        }

        /** The note on an existing lock file, or null when there is no readable note. */
        fun holder(home: File): Holder? {
            val values = readNote(home) ?: return null
            return Holder(
                pid = values["pid"]?.toLongOrNull(),
                host = values["host"]?.takeUnless { it == UNKNOWN_HOST },
                since = values["since"],
                port = values["port"]?.toIntOrNull()
            )
        }

        /** Binds the listening port; a bind failure closes [note] so no descriptor leaks. */
        private fun listen(note: RandomAccessFile): ServerSocket = try {
            ServerSocket(0, BACKLOG, InetAddress.getLoopbackAddress())
        } catch (failure: IOException) {
            note.close()
            throw failure
        }

        private fun open(note: RandomAccessFile, onCommand: (String) -> Unit): Instance? {
            // The port is bound first so that a failed lock has exactly one cleanup path:
            // there is no moment where this process holds a lock it then has to unwind.
            val server = listen(note)
            val lock = try {
                note.channel.tryLock(LOCK_OFFSET, LOCK_SIZE, false)
            } catch (_: OverlappingFileLockException) {
                // Same JVM, same file: the only way this process loses a lock it never
                // released is that it still holds one. From outside it is `tryLock == null`.
                null
            } catch (failure: IOException) {
                server.close()
                note.close()
                throw failure
            }
            if (lock == null) {
                server.close()
                note.close()
                return null
            }
            try {
                write(note, server.localPort)
            } catch (failure: IOException) {
                server.close()
                lock.release()
                note.close()
                throw failure
            }
            return Instance(note, lock, server, onCommand)
        }

        private fun write(note: RandomAccessFile, port: Int) {
            val text = buildString {
                appendLine("pid=${ProcessHandle.current().pid()}")
                appendLine("port=$port")
                appendLine("host=${hostName()}")
                appendLine("since=${LocalDateTime.now().withNano(0)}")
            }
            val bytes = text.toByteArray(UTF_8)
            if (bytes.size >= NOTE_LIMIT) throw IOException("instance note is $NOTE_LIMIT bytes or longer")
            note.seek(0)
            note.write(bytes)
            // A crash may have left a longer note behind; without the truncation its tail
            // would survive as trailing lines and the reader could pick a stale port.
            note.setLength(bytes.size.toLong())
            note.channel.force(false)
        }

        /** Best effort on purpose: the name is for a human reading a dialog, nothing else. */
        private fun hostName(): String = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault(UNKNOWN_HOST)

        private fun readNote(home: File): Map<String, String>? {
            val file = File(Scratch.directory(home), LOCK_FILE)
            if (!file.isFile) return null
            val text = runCatching {
                RandomAccessFile(file, "r").use { reader ->
                    val buffer = ByteArray(NOTE_LIMIT)
                    val length = reader.read(buffer)
                    if (length <= 0) "" else String(buffer, 0, length, UTF_8)
                }
            }.onFailure { failure -> AppLog.report("instance note read failed", failure) }.getOrNull() ?: return null
            return text.lineSequence()
                .map { it.trim() }
                .filter { it.contains('=') }
                .associate { it.substringBefore('=') to it.substringAfter('=') }
        }
    }
}

/** What [Instance.own] got for this home (ADR-0034). */
internal sealed interface Claim {

    /** This process is the instance; [instance] holds the lock and the mailbox. */
    class Held(val instance: Instance) : Claim

    /** Another process holds the home. It expects to be handed the request. */
    data object Taken : Claim

    /** The home is not usable for locking; carry on without the guard rather than not at all. */
    data class Unavailable(val reason: String) : Claim
}
