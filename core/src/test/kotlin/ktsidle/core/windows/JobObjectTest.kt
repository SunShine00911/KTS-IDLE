package ktsidle.core.windows

import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS

/**
 * These exercise the binding itself. The *wiring* — that `ProcessSession` puts its child in
 * the job, and that a force-killed parent therefore leaves nothing behind — can only be shown
 * by killing a real parent, which `OrphanProbe` does (ticket 12 acceptance).
 */
class JobObjectTest {

    @Test
    fun `the property turns the job off`() {
        val job = withDisabledProperty { JobObject.create() }

        assertNull(job, "ktsidle.jobObject=false must be honoured, otherwise the acceptance scenario cannot build an orphan")
    }

    @Test
    @DisabledOnOs(OS.WINDOWS)
    fun `posix has no job object`() {
        assertNull(JobObject.create(), "the mechanism is Windows-only by design (ADR-0023)")
    }

    /**
     * The whole point: closing the last handle terminates the members. A layout mistake in
     * [JobObject.JobObjectExtendedLimitInformation] would make `SetInformationJobObject` accept
     * the call and ignore the flag, and this is the assertion that catches it.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `closing the job kills an assigned process`() {
        val job = JobObject.create()
        assertNotNull(job, "Windows must provide a job object")

        val child = ProcessBuilder("cmd", "/c", "ping", "-n", "120", "127.0.0.1")
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()
        try {
            assertTrue(child.isAlive, "the probe process exited before it could be assigned")
            assertTrue(job!!.assign(child.pid()), "AssignProcessToJobObject refused a normal child")

            job.close()

            assertTrue(
                child.waitFor(10, TimeUnit.SECONDS),
                "closing the job handle must terminate its members; the probe survived it"
            )
        } finally {
            if (child.isAlive) child.destroyForcibly()
            child.waitFor(5, TimeUnit.SECONDS)
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `an impossible pid is refused instead of throwing`() {
        val job = JobObject.create() ?: return
        try {
            assertFalse(job.assign(Int.MAX_VALUE.toLong() + 1L), "a pid outside the 32-bit range cannot exist")
            assertFalse(job.assign(-1), "a negative pid cannot exist")
        } finally {
            job.close()
        }
    }

    /**
     * 144 bytes, not the 112 the current docs imply: the kernel still validates against the
     * original structure, which keeps four `SIZE_T` fields after `IO_COUNTERS`. Passing 112
     * comes back `ERROR_BAD_LENGTH` — a probe over (112, 96, 104, 144) accepted only 144, so
     * this number is documented by the OS rather than guessed.
     */
    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `the limit info buffer uses the layout the kernel validates`() {
        val info = JobObject.limitInfo()

        assertEquals(144, JobObject.LIMIT_INFO_SIZE)
        assertEquals(0x2000, info.getInt(JobObject.LIMIT_FLAGS_OFFSET.toLong()), "KILL_ON_JOB_CLOSE must be the only flag set")
    }

    private fun <T> withDisabledProperty(block: () -> T): T {
        val previous = System.getProperty(JobObject.DISABLE_PROPERTY)
        System.setProperty(JobObject.DISABLE_PROPERTY, "false")
        return try {
            block()
        } finally {
            if (previous == null) System.clearProperty(JobObject.DISABLE_PROPERTY)
            else System.setProperty(JobObject.DISABLE_PROPERTY, previous)
        }
    }
}
