package ktsidle.core.windows

import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledOnOs
import org.junit.jupiter.api.condition.OS

/**
 * Ticket 12's acceptance, automated: kill a parent that is running an endless loop and check
 * whether its execution process survives.
 *
 * Both directions are asserted on purpose. A test that only shows "no orphan" passes just as
 * happily when the child never started or when the kill missed. The control case runs the same
 * probe with `-Dktsidle.jobObject=false` and requires the orphan to keep spinning — that is
 * what proves the first case measures the job object and not something else.
 *
 * "Still spinning" is read from a heartbeat file the script rewrites on every pass, not from
 * the pid: a pid that is present but wedged would pass a liveness check that means nothing.
 */
@Tag("process")
class OrphanTest {

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `a force killed parent takes its execution process with it`() {
        val probe = launch(jobObject = true)
        try {
            killParent(probe.parentPid)

            assertTrue(
                probe.heartbeat.awaitStalled(10_000),
                "the execution process kept spinning after its parent was force-killed; the job object did not hold"
            )
            assertTrue(probe.hostPid.awaitGone(5_000), "the execution process is still in the process table")
        } finally {
            probe.cleanUp()
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    fun `without the job the same kill leaves an orphan`() {
        val probe = launch(jobObject = false)
        try {
            killParent(probe.parentPid)

            // The whole reason the job object exists: nothing else stops this child.
            assertTrue(
                probe.heartbeat.keepsBeating(1_500),
                "no orphan appeared, so the control run proves nothing about the job object"
            )
            assertFalse(probe.process.isAlive, "the probe should be dead by now")
        } finally {
            probe.cleanUp()
        }
    }

    private inner class Probe(
        val parentPid: Long,
        val hostPid: Long,
        val heartbeat: File,
        val process: Process
    ) {
        fun cleanUp() {
            forceKill(parentPid)
            forceKill(hostPid)
            process.waitFor(5, TimeUnit.SECONDS)
            heartbeat.delete()
        }
    }

    private fun launch(jobObject: Boolean): Probe {
        val java = File(File(System.getProperty("java.home"), "bin"), "java.exe")
        val process = ProcessBuilder(
            java.absolutePath,
            "-D${JobObject.DISABLE_PROPERTY}=$jobObject",
            "-cp",
            System.getProperty("java.class.path"),
            "ktsidle.core.OrphanProbeKt"
        ).redirectErrorStream(true).start()

        // Read on a pump thread: `readLine` on the raw stream blocks forever when the probe is
        // alive but silent, which is exactly what a slow compile looks like.
        val lines = LinkedBlockingQueue<String>()
        Thread {
            runCatching {
                BufferedReader(InputStreamReader(process.inputStream)).forEachLine { lines.put(it) }
            }
        }.apply { isDaemon = true; start() }

        var parentPid = -1L
        var hostPid = -1L
        var heartbeat: File? = null
        val seen = StringBuilder()
        val deadline = System.currentTimeMillis() + 150_000
        while (System.currentTimeMillis() < deadline && hostPid < 0) {
            val line = lines.poll(1, TimeUnit.SECONDS) ?: continue
            seen.append(line).append('\n')
            when {
                line.startsWith("PROBE parent=") -> parentPid = line.substringAfter('=').trim().toLong()
                line.startsWith("PROBE heartbeat=") -> heartbeat = File(line.substringAfter('=').trim())
                line.startsWith("PROBE child=") -> hostPid = line.substringAfter('=').trim().toLong()
                line.contains("PROBE failed") -> error("the probe never got the script running:\n$seen")
            }
        }
        if (parentPid < 0 || hostPid < 0 || heartbeat == null) {
            forceKill(parentPid.takeIf { it > 0 } ?: process.pid())
            process.destroyForcibly()
            error("the probe did not report everything in time (parent=$parentPid child=$hostPid beat=$heartbeat):\n$seen")
        }
        return Probe(parentPid, hostPid, heartbeat, process)
    }

    private fun killParent(pid: Long) {
        val taskkill = ProcessBuilder("taskkill", "/F", "/PID", pid.toString())
            .redirectErrorStream(true)
            .start()
        taskkill.waitFor(20, TimeUnit.SECONDS)
        assertTrue(
            ProcessHandle.of(pid).map { !it.isAlive }.orElse(true),
            "taskkill did not end the probe process $pid"
        )
    }

    private fun forceKill(pid: Long) {
        if (pid <= 0) return
        runCatching {
            ProcessBuilder("taskkill", "/F", "/PID", pid.toString())
                .redirectErrorStream(true)
                .start()
                .waitFor(10, TimeUnit.SECONDS)
        }
    }

    /** True once the file stops changing: the writer is gone. */
    private fun File.awaitStalled(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        var last = lastModified()
        var quietSamples = 0
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(200)
            val now = lastModified()
            quietSamples = if (now == last) quietSamples + 1 else 0
            // Two quiet samples: one could be a scheduler hiccup, not a dead writer.
            if (quietSamples >= 2) return true
            last = now
        }
        return false
    }

    /** True when the file changes across [windowMs]: the writer is still alive and looping. */
    private fun File.keepsBeating(windowMs: Long): Boolean {
        val before = lastModified()
        Thread.sleep(windowMs)
        return lastModified() > before
    }

    private fun Long.awaitGone(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (ProcessHandle.of(this).map { !it.isAlive }.orElse(true)) return true
            Thread.sleep(50)
        }
        return ProcessHandle.of(this).map { !it.isAlive }.orElse(true)
    }
}
