package ktsidle.core

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * ADR-0072: a run's working directory is part of its context — the document's folder by
 * default, or the directory the caller names explicitly. Two runs of the same file from
 * different directories are two contexts, because the child is spawned once and keeps it.
 */
class RunContextTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `the working directory defaults to the document's folder`() {
        val scripts = File(dir, "scripts").apply { mkdirs() }
        val script = File(scripts, "demo.kts")

        val context = RunContext.of(script.absolutePath, emptyList())

        assertEquals(PathIdentity.of(scripts.absolutePath), context.workingDirectory)
    }

    @Test
    fun `an explicit working directory overrides the document's folder`() {
        val script = File(dir, "demo.kts")
        val data = File(dir, "data").apply { mkdirs() }

        val context = RunContext.of(script.absolutePath, emptyList(), data.absolutePath)

        assertEquals(PathIdentity.of(data.absolutePath), context.workingDirectory)
    }

    @Test
    fun `the same document in another working directory is a different context`() {
        val script = File(dir, "demo.kts").absolutePath
        val here = File(dir, "here").apply { mkdirs() }.absolutePath
        val there = File(dir, "there").apply { mkdirs() }.absolutePath

        assertFalse(
            RunContext.of(script, emptyList(), here).sameAs(RunContext.of(script, emptyList(), there))
        )
    }

    @Test
    fun `the same document in the same working directory is the same context`() {
        val script = File(dir, "demo.kts").absolutePath
        val data = File(dir, "data").apply { mkdirs() }.absolutePath

        assertTrue(
            RunContext.of(script, listOf("--x"), data)
                .sameAs(RunContext.of(script, listOf("--x"), File(data, ".").absolutePath))
        )
    }
}
