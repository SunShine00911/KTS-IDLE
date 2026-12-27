package ktsidle.app

import org.junit.jupiter.api.Assertions.assertArrayEquals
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
import java.io.FileOutputStream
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
    fun `a save sweeps a stale temp left by an interrupted save`() {
        val file = File(dir, "crashed.kts").apply { writeText("old") }
        val stale = File(dir, "crashed.kts.tmp-0123abcd").apply { writeText("half") }
        assertTrue(stale.setLastModified(System.currentTimeMillis() - 2 * ScriptFiles.STALE_TEMP_MS))

        ScriptFiles.writeAtomically(file, "new")

        assertEquals("new", file.readText())
        assertFalse(stale.exists(), "a stale temp of the same target must be swept")
    }

    @Test
    fun `a stale temp that cannot be deleted leaves a log line`() {
        val log = AppLog.install(File(dir, "home"), redirectStderr = false)
        try {
            assertNotNull(log, "the log has to be creatable in a writable home")
            val locked = File(dir, "locked.kts.tmp-0123abcd").apply { writeText("half") }
            assertTrue(locked.setLastModified(System.currentTimeMillis() - 2 * ScriptFiles.STALE_TEMP_MS))
            // An open handle keeps Windows from deleting the file; the sweep must say so
            // instead of dropping the failed delete on the floor (ADR-0071).
            FileOutputStream(locked).use { stream ->
                stream.write(1)
                stream.flush()
                assertEquals(0, ScriptFiles.sweepTemps(dir, minAgeMs = 0, targetName = "locked.kts"))
            }

            assertTrue(locked.exists(), "the open file cannot be deleted")
            val text = log!!.readText()
            assertTrue("[files]" in text && locked.name in text, text)
        } finally {
            AppLog.close()
        }
    }

    @Test
    fun `a fresh temp and another target's temp are left alone`() {
        val target = File(dir, "target.kts")
        val fresh = File(dir, "target.kts.tmp-0123abcd").apply { writeText("in flight") }
        val other = File(dir, "other.kts.tmp-89abcdef").apply {
            writeText("old")
            setLastModified(System.currentTimeMillis() - 2 * ScriptFiles.STALE_TEMP_MS)
        }
        val notes = File(dir, "notes.tmp-nothex").apply { writeText("not ours") }

        ScriptFiles.writeAtomically(target, "body")

        assertTrue(fresh.exists(), "a temp newer than the stale threshold may be an active save")
        assertTrue(other.exists(), "another target's temp is not this save's residue")
        assertTrue(notes.exists(), "a name that is not a temp pattern must never be swept")
    }

    @Test
    fun `a startup sweep clears every temp shape in the directory`() {
        val target = File(dir, "a.kts.tmp-0123abcd").apply { writeText("x") }
        val keep = File(dir, "a.kts").apply { writeText("y") }

        assertEquals(1, ScriptFiles.sweepTemps(dir, minAgeMs = 0))

        assertFalse(target.exists())
        assertTrue(keep.exists())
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

    // ---- ticket 32 / v12-01: strict decoding, and the encoding a file really has ----------

    @Test
    fun `a gbk file is offered as gb18030 instead of decoded with replacement characters`() {
        val file = File(dir, "gbk.kts")
        file.writeBytes("// 中文注释".toByteArray(charset("GBK")))

        val failure = assertThrows(UndecodableException::class.java) { ScriptFiles.read(file) }

        assertEquals("gbk.kts", failure.file.name)
        assertTrue(failure.message!!.contains("UTF-8"), "the message has to name the encoding")
        assertEquals(ScriptEncoding.GB18030, failure.fallback, "GB18030 is the one value that would work")
    }

    @Test
    fun `naming the fallback opens the gbk file as gb18030`() {
        val file = File(dir, "gbk-open.kts")
        file.writeBytes("// 中文注释".toByteArray(charset("GBK")))

        val loaded = ScriptFiles.load(file, ScriptEncoding.GB18030)

        assertEquals("// 中文注释", loaded.text)
        assertEquals(ScriptEncoding.GB18030, loaded.encoding)
    }

    @Test
    fun `a gbk file saved as gb18030 keeps every byte`() {
        val bytes = "// 中文注释\nval 名字 = 1\n".toByteArray(charset("GBK"))
        val file = File(dir, "gbk-round.kts").apply { writeBytes(bytes) }

        val loaded = ScriptFiles.load(file, ScriptEncoding.GB18030)
        ScriptFiles.writeAtomically(file, loaded.text, loaded.eol, loaded.encoding)

        assertArrayEquals(bytes, file.readBytes())
    }

    /**
     * `A6 D9` is one of the 100 pairs where the two tables disagree: GBK says U+E78D (private
     * use), GB18030 says U+FE10 (vertical form). Reading with GBK and writing with GB18030
     * would silently rewrite this byte on the first save, which is why the tab reads with the
     * same value it writes with (ADR-0055).
     */
    @Test
    fun `a byte pair the two tables disagree on still round-trips`() {
        val bytes = byteArrayOf(0xA6.toByte(), 0xD9.toByte())
        val file = File(dir, "pua.kts").apply { writeBytes(bytes) }

        val loaded = ScriptFiles.load(file, ScriptEncoding.GB18030)
        ScriptFiles.writeAtomically(file, loaded.text, loaded.eol, loaded.encoding)

        assertEquals("\uFE10", loaded.text)
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun `a byte order mark is not part of the text but comes back on a save`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "val a = 1".toByteArray(Charsets.UTF_8)
        val file = File(dir, "bom.kts").apply { writeBytes(bytes) }

        val loaded = ScriptFiles.load(file)

        assertEquals("val a = 1", loaded.text)
        assertEquals(ScriptEncoding.UTF8_BOM, loaded.encoding)

        ScriptFiles.writeAtomically(file, loaded.text, loaded.eol, loaded.encoding)
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun `a utf-16 file with a bom keeps the bom and every byte`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "val a = 1 // 中文".toByteArray(Charsets.UTF_16LE)
        val file = File(dir, "utf16le.kts").apply { writeBytes(bytes) }

        val loaded = ScriptFiles.load(file)

        assertEquals("val a = 1 // 中文", loaded.text)
        assertEquals(ScriptEncoding.UTF16LE, loaded.encoding)

        ScriptFiles.writeAtomically(file, loaded.text, loaded.eol, loaded.encoding)
        assertArrayEquals(bytes, file.readBytes())
    }

    @Test
    fun `utf-16 with the opposite byte order is refused instead of decoded into mojibake`() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "val a = 1".toByteArray(Charsets.UTF_16LE)
        val file = File(dir, "utf16le-as-be.kts").apply { writeBytes(bytes) }

        val failure = assertThrows(UndecodableException::class.java) { ScriptFiles.load(file, ScriptEncoding.UTF16BE) }

        assertTrue(failure.message!!.contains("UTF-16"), failure.message!!)
        assertNull(failure.fallback, "a mismatched BOM is not something another encoding can rescue")
    }

    @Test
    fun `utf-16 without a bom is refused even when explicitly chosen`() {
        // Without a BOM the byte order is a guess; accepting it would save back with an
        // invented BOM or with the wrong order, changing the file bytes (ADR-0066).
        val bytes = "val a = 1 // 中文".toByteArray(Charsets.UTF_16BE)
        val file = File(dir, "nobom.kts").apply { writeBytes(bytes) }

        val failure = assertThrows(UndecodableException::class.java) {
            ScriptFiles.load(file, ScriptEncoding.UTF16LE)
        }

        assertTrue(failure.message!!.contains("BOM"), failure.message!!)
        assertNull(failure.fallback, "a missing BOM cannot be rescued by another encoding")
        assertArrayEquals(bytes, file.readBytes(), "a refused open must not touch the file")
    }

    /**
     * `C2 80` is a GBK character (U+8059) and, byte for byte, a valid two-byte UTF-8 sequence
     * (U+0080). 8% of the GBK space is like this, so a "try UTF-8 first" probe cannot be right
     * by construction — this is the case the menu's reopen exists for (ADR-0055).
     */
    @Test
    fun `a gbk file that happens to be valid utf-8 opens as utf-8 and can be reopened`() {
        val bytes = byteArrayOf(0xC2.toByte(), 0x80.toByte())
        val file = File(dir, "coincidence.kts").apply { writeBytes(bytes) }

        val probed = ScriptFiles.load(file)
        assertEquals(ScriptEncoding.UTF8, probed.encoding)
        assertEquals("\u0080", probed.text)

        assertEquals("\u8059", ScriptFiles.load(file, ScriptEncoding.GB18030).text)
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

        val failure = assertThrows(UndecodableException::class.java) { ScriptFiles.read(file) }

        assertTrue(failure.message!!.contains("U+0000"), failure.message!!)
        assertTrue(failure.message!!.contains("UTF-16"), failure.message!!)
        assertNull(failure.fallback, "no encoding makes those NULs go away")
    }

    /**
     * A lone surrogate is the only thing left that an encoder can refuse: GB18030 covers the
     * whole BMP and every supplementary character. No keyboard produces one, which is why the
     * test builds the string by hand — the branch is a fuse, not a path.
     */
    @Test
    fun `a character the encoding cannot hold stops the save`() {
        val file = File(dir, "lone.kts").apply { writeText("val a = 1") }
        val before = file.readBytes()

        val failure = assertThrows(UnencodableException::class.java) {
            ScriptFiles.writeAtomically(file, "val a = \"\uD800\"", ScriptFiles.Eol.LF, ScriptEncoding.GB18030)
        }

        assertTrue(failure.message!!.contains("U+D800"), failure.message!!)
        assertArrayEquals(before, file.readBytes(), "a refused save must not touch the file")
        assertEquals(listOf("lone.kts"), dir.list()!!.sorted(), "the temp file was left behind")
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
    fun `a lone carriage return is normalised into the buffer and saved as crlf`() {
        val file = File(dir, "bare-cr.kts").apply { writeText("val a = 1\rval b = 2\r\n") }

        val loaded = ScriptFiles.load(file)

        assertFalse('\r' in loaded.text, "the buffer must hold only LF: ${loaded.text}")
        assertEquals("val a = 1\nval b = 2\n", loaded.text)
        assertTrue(loaded.mixedEol)

        ScriptFiles.writeAtomically(file, loaded.text, loaded.eol, loaded.encoding)
        assertEquals("val a = 1\r\nval b = 2\r\n", file.readText())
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

    @Test
    fun `reopening a bom file as plain utf-8 strips the mark instead of leaving U+FEFF`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "val a = 1".toByteArray(Charsets.UTF_8)
        val file = File(dir, "bom-reopen.kts").apply { writeBytes(bytes) }

        val loaded = ScriptFiles.load(file, ScriptEncoding.UTF8)

        assertEquals("val a = 1", loaded.text, "the BOM is a mark, not a character in the buffer")
        assertEquals(ScriptEncoding.UTF8, loaded.encoding)

        ScriptFiles.writeAtomically(file, loaded.text, loaded.eol, loaded.encoding)
        assertArrayEquals("val a = 1".toByteArray(Charsets.UTF_8), file.readBytes())
    }

    @Test
    fun `utf-8 bom is offered in the reopen menu and keeps the mark on save`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "val a = 1".toByteArray(Charsets.UTF_8)
        val file = File(dir, "bom-menu.kts").apply { writeBytes(bytes) }

        assertTrue(ScriptEncoding.UTF8_BOM in ScriptEncoding.rereadable)

        val loaded = ScriptFiles.load(file, ScriptEncoding.UTF8_BOM)

        assertEquals("val a = 1", loaded.text)
        assertEquals(ScriptEncoding.UTF8_BOM, loaded.encoding)
        ScriptFiles.writeAtomically(file, loaded.text, loaded.eol, loaded.encoding)
        assertArrayEquals(bytes, file.readBytes())
    }

}
