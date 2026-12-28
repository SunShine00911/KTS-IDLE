package ktsidle.core

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * ADR-0072: the execution process is spawned in the document's folder (or an explicit
 * override), so relative paths a script uses point where the script lives. A real child
 * JVM is the only place `user.dir` can be observed, hence `@Tag("process")` (ADR-0035).
 */
@Tag("process")
class ProcessSessionWorkingDirectoryTest {

    @TempDir
    lateinit var dir: File

    private val process = ProcessSession()

    @AfterEach
    fun tearDown() {
        process.close()
        // ADR-0072: the child's working directory is now inside @TempDir. Windows refuses to
        // delete a directory while a process still holds it as its current directory, so wait
        // for the kill to land and the OS to release the handle before JUnit removes the tree.
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline && !clearTempTree()) Thread.sleep(20)
        assertTrue(clearTempTree(), "the temp tree must be removable after close()")
    }

    private fun clearTempTree(): Boolean = dir.listFiles()?.all { it.deleteRecursively() } ?: true

    @Test
    fun `a saved script runs in its own folder and relative writes land there`() {
        val scripts = File(dir, "scripts").apply { mkdirs() }
        val script = File(scripts, "demo.kts").apply { writeText("val a = 1") }

        val result = process.executeScript(
            """println(java.lang.System.getProperty("user.dir")); java.io.File("probe.txt").writeText("ok")""",
            script.absolutePath
        )

        assertTrue(result.errors.isEmpty(), "unexpected diagnostics: ${result.errors}")
        assertTrue(PathIdentity.same(result.stdout.trim(), scripts.absolutePath), "user.dir was '${result.stdout.trim()}'")
        assertTrue(File(scripts, "probe.txt").isFile, "a relative write must land beside the script")
    }

    @Test
    fun `an explicit working directory overrides the document's folder`() {
        val scripts = File(dir, "scripts").apply { mkdirs() }
        val data = File(dir, "data").apply { mkdirs() }
        val script = File(scripts, "demo.kts").apply { writeText("val a = 1") }

        val result = process.executeScript(
            """println(java.lang.System.getProperty("user.dir"))""",
            script.absolutePath,
            workingDirectory = data.absolutePath
        )

        assertTrue(result.errors.isEmpty(), "unexpected diagnostics: ${result.errors}")
        assertTrue(PathIdentity.same(result.stdout.trim(), data.absolutePath), "user.dir was '${result.stdout.trim()}'")
    }

    @Test
    fun `changing the working directory replaces the child and says why`() {
        val script = File(dir, "demo.kts").apply { writeText("val a = 1") }
        val here = File(dir, "here").apply { mkdirs() }
        val there = File(dir, "there").apply { mkdirs() }
        val notices = CopyOnWriteArrayList<String>()
        process.addListener { event ->
            if (event is SessionEvent.Notice) notices += event.message
        }
        process.executeScript("val warm = 1", script.absolutePath, workingDirectory = here.absolutePath)
        val before = process.childPid

        process.executeScript("println(2)", script.absolutePath, workingDirectory = there.absolutePath)

        assertNotEquals(before, process.childPid, "a new working directory must spawn a new child")
        assertTrue(
            notices.any { it == "运行上下文已改变，会话已重置（文件：demo.kts）" },
            "expected the reset notice, got $notices"
        )
    }

    @Test
    fun `the same document and directory keep the child process`() {
        val scripts = File(dir, "scripts").apply { mkdirs() }
        val script = File(scripts, "demo.kts").apply { writeText("val a = 1") }
        assertEquals(0, process.executeScript("val kept = 1", script.absolutePath).errors.size)
        val before = process.childPid

        val second = process.executeScript("println(kept + 1)", script.absolutePath)

        assertEquals(before, process.childPid, "same context must not respawn")
        assertEquals("2", second.stdout.trim())
    }
}
