package ktsidle.app

import ktsidle.core.PathIdentity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ScratchTest {

    @TempDir
    lateinit var home: File

    @Test
    fun `writes the document to the fixed scratch path`() {
        val written = Scratch.write("val answer = 42", home)

        assertTrue(PathIdentity.same(written.path, File(File(home, ".kts-idle"), "temp.kts").path), written.path)
        assertEquals("val answer = 42", written.readText())
    }

    @Test
    fun `a second write replaces the first, leaving one file`() {
        Scratch.write("val first = 1", home)
        Scratch.write("val second = 2", home)

        val files = File(home, ".kts-idle").listFiles()?.filter { it.isFile } ?: emptyList()
        assertEquals(1, files.size, "the scratch path is one file, not one per run: $files")
        assertEquals("val second = 2", files.single().readText())
    }

    @Test
    fun `a home that is not a directory fails instead of running from nowhere`() {
        val notADirectory = File(home, "occupied").apply { writeText("x") }

        val failure = runCatching { Scratch.write("val a = 1", notADirectory) }

        assertTrue(failure.isFailure, "a scratch path under a file cannot exist")
    }

    @Test
    fun `discard removes the file and the directory it created`() {
        val target = Scratch.write("val a = 1", home)

        Scratch.discard(target)

        assertFalse(target.exists(), "the scratch file survived the cleanup")
        assertFalse(File(home, ".kts-idle").exists(), "an empty .kts-idle is residue too")
    }

    @Test
    fun `discard keeps a scratch directory that holds something else`() {
        val target = Scratch.write("val a = 1", home)
        val other = File(target.parentFile, "notes.txt").apply { writeText("keep") }

        Scratch.discard(target)

        assertFalse(target.exists())
        assertTrue(other.exists(), "cleanup must not take someone else's file with it")
    }

    /** ADR-0063: startup and the shutdown hook clean the fixed path without touching siblings. */
    @Test
    fun `the fixed scratch path can be discarded while other files in the directory survive`() {
        val target = Scratch.write("val leftover = 1", home)
        val sibling = File(Scratch.directory(home), "instance.lock").apply { writeText("held") }

        assertEquals(File(File(home, ".kts-idle"), "temp.kts"), Scratch.file(home))
        Scratch.discard(Scratch.file(home))

        assertFalse(target.exists(), "the fixed scratch file is what startup and exit clean up")
        assertTrue(sibling.exists(), "other files in .kts-idle are not scratch residue")
        assertTrue(Scratch.directory(home).isDirectory, "a directory holding a lock must not be removed")
    }

    /** ADR-0063: the startup sweep under the instance lock clears stale temps and temp.kts. */
    @Test
    fun `startup sweep removes leftover scratch and stale temps but keeps siblings`() {
        val leftover = Scratch.write("val leftover = 1", home)
        val staleTemp = File(Scratch.directory(home), "temp.kts.tmp-1234abcd").apply { writeText("tmp") }
        val lock = File(Scratch.directory(home), "instance.lock").apply { writeText("held") }

        Scratch.sweepLeftovers(home)

        assertFalse(leftover.exists())
        assertFalse(staleTemp.exists())
        assertTrue(lock.exists())
    }

}
