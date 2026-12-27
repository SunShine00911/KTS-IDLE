package ktsidle.core.windows

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString

/**
 * The Windows Job Object the execution processes live in (ADR-0023, ticket 12).
 *
 * The other two defenses cover an orderly exit and a terminated socket. Neither covers a
 * parent that is force-killed (`taskkill /F`, Task Manager): the child never sees EOF, so a
 * `while (true) {}` keeps burning a core forever. A job object with
 * `JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE` is the only kernel-level answer — when the last
 * handle to the job goes away, which includes the parent process dying, Windows kills every
 * member.
 *
 * Deliberately soft-failing. Missing JNA, an old Windows, a hostile security policy: each
 * returns `null` and the two existing defenses stay in charge. The alternative — refusing to
 * start — would trade a rare orphan for a broken IDE.
 *
 * Only the 64-bit entry points are exercised: the shipped runtime is 64-bit (ADR-0009), and
 * on Win64 there is a single calling convention, so `Library` (cdecl) is correct here even
 * though 32-bit Win32 would need `StdCallLibrary`.
 */
class JobObject private constructor(
    private val kernel32: Kernel32,
    private val handle: Pointer
) : AutoCloseable {

    /**
     * Puts the process with [pid] into this job. Returns false instead of throwing: a caller
     * has nothing useful to do with an exception here, and the fallback is the same either way.
     */
    fun assign(pid: Long): Boolean {
        if (pid <= 0 || pid > Int.MAX_VALUE) return false
        // PROCESS_SET_QUOTA and PROCESS_TERMINATE are the two rights AssignProcessToJobObject
        // documents; opening with anything less fails with access denied.
        val process = kernel32.OpenProcess(PROCESS_SET_QUOTA or PROCESS_TERMINATE, false, pid.toInt())
            ?: return false
        return try {
            kernel32.AssignProcessToJobObject(handle, process)
        } finally {
            kernel32.CloseHandle(process)
        }
    }

    /** Terminates every process in the job, including grandchildren the script started. */
    fun terminate(exitCode: Int = 1): Boolean = kernel32.TerminateJobObject(handle, exitCode)

    /**
     * Closing the last handle is what triggers the kill, so this is not a tidy-up call: it
     * terminates every process still in the job.
     */
    override fun close() {
        kernel32.CloseHandle(handle)
    }

    companion object {
        /**
         * Set to `false` to run without the job. Exists so the acceptance scenario can build
         * the orphan on purpose — a test that cannot fail proves nothing (ticket 12).
         */
        const val DISABLE_PROPERTY: String = "ktsidle.jobObject"

        private const val JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE = 0x0000_2000
        private const val JOB_OBJECT_EXTENDED_LIMIT_INFORMATION = 9
        private const val PROCESS_TERMINATE = 0x0001
        private const val PROCESS_SET_QUOTA = 0x0100

        /**
         * `sizeof(JOBOBJECT_EXTENDED_LIMIT_INFORMATION)` as the kernel validates it: 64 bytes of
         * `JOBOBJECT_BASIC_LIMIT_INFORMATION`, 48 bytes of `IO_COUNTERS`, and — the part most
         * definitions leave out — four more `SIZE_T` fields (`ProcessMemoryLimit`,
         * `JobMemoryLimit`, `PeakProcessMemoryUsed`, `PeakJobMemoryUsed`) that the modern docs
         * no longer show but the binary contract still expects. 112 (the size the current
         * documentation implies) is rejected with `ERROR_BAD_LENGTH`; 144 is accepted.
         */
        internal const val LIMIT_INFO_SIZE = 144

        /** `LimitFlags` sits right after the two `LARGE_INTEGER` time limits. */
        internal const val LIMIT_FLAGS_OFFSET = 16

        /** Overridable so tests can assert on the message instead of on stderr. */
        internal var reporter: (String) -> Unit = { System.err.println("ktsidle: $it") }
        private var reported = false

        /** ADR-0023: the mechanism is Windows-only. POSIX has PDEATHSIG, macOS has nothing. */
        val isWindows: Boolean = System.getProperty("os.name", "").startsWith("Windows")

        /** Read on every call, not cached: the acceptance scenario flips it via `-D`. */
        fun isEnabled(): Boolean =
            System.getProperty(DISABLE_PROPERTY)?.trim()?.lowercase() !in setOf("false", "0", "off")

        fun create(): JobObject? {
            if (!isEnabled() || !isWindows) return null
            return try {
                val kernel32 = Native.load("kernel32", Kernel32::class.java)
                val handle = kernel32.CreateJobObjectW(null, null)
                if (handle == null) {
                    reportOnce("Job Object unavailable (CreateJobObjectW failed); force-kill protection is off")
                    return null
                }
                val info = limitInfo()
                if (!kernel32.SetInformationJobObject(handle, JOB_OBJECT_EXTENDED_LIMIT_INFORMATION, info, LIMIT_INFO_SIZE)) {
                    val code = kernel32.GetLastError()
                    kernel32.CloseHandle(handle)
                    reportOnce("Job Object could not be configured (GetLastError=$code); force-kill protection is off")
                    return null
                }
                JobObject(kernel32, handle)
            } catch (failure: Throwable) {
                // NoClassDefFoundError when the jar is missing, UnsatisfiedLinkError on an
                // exotic JVM. Both mean "no protection", never "do not start".
                reportOnce("Job Object unavailable (${failure.javaClass.simpleName}); force-kill protection is off")
                null
            }
        }

        private fun reportOnce(message: String) {
            if (reported) return
            reported = true
            reporter(message)
        }

        /**
         * The `JOBOBJECT_EXTENDED_LIMIT_INFORMATION` buffer, written by documented offset.
         *
         * A field-by-field JNA `Structure` mirror was tried first and rejected with
         * `ERROR_BAD_LENGTH`; `NativeLong` for `SIZE_T` was one reason (Win64 keeps C `long` at
         * 32 bits), and the missing 32-byte legacy tail was the other. Rather than keep
         * second-guessing JNA's alignment arithmetic for a struct this small, the offsets are
         * spelled out and every field stays zero — one flag is all we want, not a quota.
         */
        internal fun limitInfo(): Pointer {
            val buffer = Memory(LIMIT_INFO_SIZE.toLong())
            buffer.setInt(LIMIT_FLAGS_OFFSET.toLong(), JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE)
            return buffer
        }
    }

    /** Only the exports actually used; naming them with their real `W` suffix avoids a mapper. */
    internal interface Kernel32 : Library {
        fun CreateJobObjectW(attributes: Pointer?, name: WString?): Pointer?
        fun SetInformationJobObject(job: Pointer, infoClass: Int, info: Pointer, length: Int): Boolean
        fun AssignProcessToJobObject(job: Pointer, process: Pointer): Boolean
        fun TerminateJobObject(job: Pointer, exitCode: Int): Boolean
        fun OpenProcess(desiredAccess: Int, inheritHandle: Boolean, processId: Int): Pointer?
        fun CloseHandle(handle: Pointer): Boolean
        fun GetLastError(): Int
    }
}

/**
 * The one job every execution process joins.
 *
 * Process-wide rather than per-child: the property we want is "no member outlives the parent",
 * and a single job expresses exactly that. A per-child job would need closing on every
 * `stop()` — and closing it kills the child, which `retireChild` already does on purpose.
 *
 * The handle is never closed by us. The OS closes it when the parent dies, which is the whole
 * point: a force-killed parent cannot run cleanup code, but the kernel still tears the job down.
 */
object ChildJob {

    @Volatile private var job: JobObject? = null
    @Volatile private var created = false
    private val lock = Any()

    /**
     * A job of the child's own, so stopping that child can terminate its process tree without
     * touching any other execution process. Null when the job is unavailable or Windows
     * refuses a second (nested) job — the shared job still protects against a parent crash.
     */
    fun isolate(process: Process, log: (String) -> Unit = {}): JobObject? {
        val own = JobObject.create() ?: return null
        val assigned = runCatching { own.assign(process.pid()) }
        if (assigned.getOrDefault(false)) return own
        val reason = assigned.exceptionOrNull()?.let {
            "${it.javaClass.simpleName}: ${it.message}"
        } ?: "AssignProcessToJobObject returned false"
        log(
            "[session] could not isolate execution process ${process.pid()}; " +
                "Stop/restart will not terminate its descendants: $reason"
        )
        own.close()
        return null
    }

    /** @return true when the process is now protected; false means only the old defenses apply. */
    fun assign(process: Process): Boolean {
        val target = job ?: synchronized(lock) {
            job ?: if (created) null else JobObject.create().also {
                created = true
                job = it
            }
        } ?: return false
        return try {
            target.assign(process.pid())
        } catch (failure: Throwable) {
            false
        }
    }
}
