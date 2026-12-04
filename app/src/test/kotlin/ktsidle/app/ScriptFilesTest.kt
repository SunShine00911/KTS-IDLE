package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException

class ScriptFilesTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `writes and reads utf-8 scripts`() {
        val file = File(dir, "demo.kts")
        val source = "// 中文注释\nprintln(\"你好，KTS\")"

        ScriptFiles.write(file, source)

        assertEquals(source, ScriptFiles.read(file))
    }

    @Test
    fun `adds the kts extension only when the name has none`() {
        assertEquals(File(dir, "demo.kts"), ScriptFiles.withKtsExtension(File(dir, "demo")))
        assertEquals(File(dir, "demo.kts"), ScriptFiles.withKtsExtension(File(dir, "demo.kts")))
        assertEquals(File(dir, "notes.txt"), ScriptFiles.withKtsExtension(File(dir, "notes.txt")))
    }

    @Test
    fun `title shows the file name and the unsaved marker`() {
        assertEquals("未命名 — KTS IDLE", ScriptFiles.title(null, dirty = false))
        assertEquals("demo.kts — KTS IDLE", ScriptFiles.title(File("demo.kts"), dirty = false))
        assertEquals("* demo.kts — KTS IDLE", ScriptFiles.title(File("demo.kts"), dirty = true))
    }

    // ---- ticket 10: atomic saves, stamps and copies -------------------------

    @Test
    fun `an atomic save leaves no temp file behind`() {
        val file = File(dir, "clean.kts")

        val outcome = ScriptFiles.writeAtomically(file, "val saved = 1")

        assertEquals("val saved = 1", file.readText())
        assertTrue(outcome.atomic, "a local disk should support an atomic rename")
        assertEquals(
            listOf("clean.kts"),
            dir.list()!!.sorted(),
            "a temp file survived the save: ${dir.list()!!.toList()}"
        )
    }

    @Test
    fun `an atomic save replaces the previous contents`() {
        val file = File(dir, "replace.kts").apply { writeText("old contents") }

        ScriptFiles.writeAtomically(file, "new")

        assertEquals("new", file.readText())
        assertEquals(listOf("replace.kts"), dir.list()!!.sorted())
    }

    @Test
    fun `a failed save keeps the old file and cleans up`() {
        val file = File(dir, "locked.kts").apply { writeText("original") }
        assertTrue(file.setWritable(false), "could not make the file read-only for the test")
        try {
            assertThrows(IOException::class.java) { ScriptFiles.writeAtomically(file, "replacement") }
        } finally {
            file.setWritable(true)
        }

        assertEquals("original", file.readText(), "a failed save must not truncate the target")
        assertEquals(listOf("locked.kts"), dir.list()!!.sorted(), "the temp file was left behind")
    }

    @Test
    fun `a save into a missing directory fails instead of creating one`() {
        val orphan = File(File(dir, "gone"), "child.kts")

        assertThrows(IOException::class.java) { ScriptFiles.writeAtomically(orphan, "x") }
    }

    @Test
    fun `the stamp follows the size and the modification time`() {
        val file = File(dir, "stamped.kts").apply { writeText("one") }
        val first = ScriptFiles.stamp(file)

        assertNotNull(first)
        file.writeText("three") // different size, so this works even on a coarse clock

        assertNotEquals(first, ScriptFiles.stamp(file))
        assertNull(ScriptFiles.stamp(File(dir, "not-there.kts")))
    }

    @Test
    fun `a copy is written without disturbing the original`() {
        val original = File(dir, "source.kts").apply { writeText("val a = 1") }
        val copy = File(dir, "copy.kts")

        ScriptFiles.writeCopy(copy, "val a = 2")

        assertEquals("val a = 1", original.readText())
        assertEquals("val a = 2", copy.readText())
    }
}
