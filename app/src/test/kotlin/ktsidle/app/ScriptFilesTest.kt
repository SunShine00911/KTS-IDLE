package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

        ScriptFiles.writeAtomically(copy, "val a = 2")

        assertEquals("val a = 1", original.readText())
        assertEquals("val a = 2", copy.readText())
    }

    // ---- ticket 32: strict decoding -----------------------------------------

    @Test
    fun `a gbk file is refused instead of decoded with replacement characters`() {
        val file = File(dir, "gbk.kts")
        file.writeBytes("// 中文注释".toByteArray(charset("GBK")))

        val failure = assertThrows(ScriptFiles.NotUtf8Exception::class.java) { ScriptFiles.read(file) }

        assertEquals("gbk.kts", failure.file.name)
        assertTrue(failure.message!!.contains("UTF-8"), "the message has to name the encoding")
    }

    @Test
    fun `a byte order mark is not part of the text`() {
        val file = File(dir, "bom.kts")
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        file.writeBytes(bom + "val a = 1".toByteArray(Charsets.UTF_8))

        assertEquals("val a = 1", ScriptFiles.read(file))
    }

    /**
     * A UTF-16 file holding only ASCII is byte-for-byte valid UTF-8: every code unit has a
     * zero high byte, which the strict decoder happily accepts. The result is text with an
     * invisible NUL between every character, and one save would write those NULs back as
     * UTF-8. Kotlin source never contains U+0000, so its presence is the tell.
     */
    @Test
    fun `utf-16 without a bom is refused instead of opened with nul characters`() {
        val file = File(dir, "utf16.kts")
        file.writeBytes("val a = 1".toByteArray(Charsets.UTF_16LE))

        val failure = assertThrows(ScriptFiles.NotUtf8Exception::class.java) { ScriptFiles.read(file) }

        assertTrue(failure.message!!.contains("U+0000"), failure.message!!)
        assertTrue(failure.message!!.contains("UTF-16"), failure.message!!)
    }

    // ---- ticket 33: line endings --------------------------------------------

    @Test
    fun `crlf is normalised for the buffer and remembered for the save`() {
        val file = File(dir, "crlf.kts").apply { writeText("val a = 1\r\nval b = 2\r\n") }

        val loaded = ScriptFiles.load(file)

        assertEquals("val a = 1\nval b = 2\n", loaded.text)
        assertEquals(ScriptFiles.Eol.CRLF, loaded.eol)
        assertFalse(loaded.mixedEol, "one convention is not a mixed file")
    }

    @Test
    fun `an lf file is read as lf`() {
        val file = File(dir, "lf.kts").apply { writeText("val a = 1\n") }

        assertEquals(ScriptFiles.Eol.LF, ScriptFiles.load(file).eol)
    }

    @Test
    fun `a file with both conventions is reported as mixed`() {
        val file = File(dir, "mixed.kts").apply { writeText("val a = 1\nval b = 2\r\n") }

        val loaded = ScriptFiles.load(file)

        assertTrue(loaded.mixedEol, "the status bar can only warn if load notices")
        assertEquals(ScriptFiles.Eol.CRLF, loaded.eol)
    }

    @Test
    fun `a lone carriage return also counts as mixed`() {
        val file = File(dir, "old-mac.kts").apply { writeText("val a = 1\rval b = 2\r\n") }

        assertTrue(ScriptFiles.load(file).mixedEol)
    }

    @Test
    fun `a mixed file is treated as crlf so one save settles it`() {
        assertEquals(ScriptFiles.Eol.CRLF, ScriptFiles.Eol.detect("a\nb\r\n"))
        assertEquals(ScriptFiles.Eol.LF, ScriptFiles.Eol.detect("a\nb\n"))
    }

    @Test
    fun `writing converts the buffer breaks exactly once`() {
        assertEquals("a\r\nb\r\n", ScriptFiles.toDisk("a\nb\n", ScriptFiles.Eol.CRLF))
        assertEquals("a\nb\n", ScriptFiles.toDisk("a\nb\n", ScriptFiles.Eol.LF))
    }

    @Test
    fun `a crlf save round-trips through load`() {
        val file = File(dir, "round-trip.kts")

        ScriptFiles.writeAtomically(file, "val a = 1\n", ScriptFiles.Eol.CRLF)

        assertEquals("val a = 1\r\n", file.readText())
        assertEquals("val a = 1\n", ScriptFiles.read(file))
    }
}
