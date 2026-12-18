package ktsidle.app

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.swing.JMenu
import javax.swing.JMenuItem

/**
 * What a document is bound to once it has a path: opening and saving, the overwrite guard,
 * a file that changed or vanished under the window, line endings, and the recent list
 * (ADR-0024, ADR-0038).
 */
class PanelFilesTest : PanelFixture() {

    // ---- opening and saving a file ----------------------------------------

    @Test
    fun `opens an existing script and saves the edits back`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        panel.loadScript(file)

        assertEquals("println(1)", panel.scriptText())
        assertEquals("demo.kts — KTS IDLE", panel.documentTitle())

        panel.setScriptText("println(2)")
        assertEquals("* demo.kts — KTS IDLE", panel.documentTitle())

        panel.saveScript()
        assertEquals("println(2)\n", file.readText())
        assertEquals("demo.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `unsaved marker clears when the text matches the file again`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)

        panel.setScriptText("println(2)")
        assertEquals("* demo.kts — KTS IDLE", panel.documentTitle())

        panel.setScriptText("println(1)")
        assertEquals("demo.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `save as appends the kts extension`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val x = 1")

        val target = File(dir, "scratch")
        panel.saveScriptTo(target)

        assertEquals("val x = 1\n", File(dir, "scratch.kts").readText())
        assertEquals("scratch.kts — KTS IDLE", panel.documentTitle())
    }

    // ---- a file changed outside the window --------------------------------

    @Test
    fun `a file changed outside is offered for reload when its tab comes back`() {
        val file = File(dir, "external.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.newScript()
        file.writeText("val v = 2 // edited elsewhere")
        panel.externalChangePrompt = { ExternalChangeChoice.RELOAD }

        panel.selectTab(0)

        assertEquals("val v = 2 // edited elsewhere", panel.scriptText())
        assertEquals("external.kts — KTS IDLE", panel.documentTitle(), "a reload is not an edit")
    }

    @Test
    fun `keeping the buffer does not ask again for the same change`() {
        val file = File(dir, "keep.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.newScript()
        file.writeText("val v = 2 // edited elsewhere")
        var asked = 0
        panel.externalChangePrompt = {
            asked++
            ExternalChangeChoice.KEEP
        }

        panel.selectTab(0)
        assertEquals("val v = 1", panel.scriptText())

        panel.selectTab(1)
        panel.selectTab(0)

        assertEquals(1, asked, "the same disk state must not be reported twice")
    }

    @Test
    fun `saving over an externally changed file asks first`() {
        val file = File(dir, "overwrite.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        var asked = false
        panel.overwritePrompt = { _, deleted ->
            asked = true
            assertFalse(deleted, "the file still exists")
            OverwriteChoice.OVERWRITE
        }

        assertTrue(panel.saveScript())

        assertTrue(asked, "a save that overwrites someone else's edit must ask")
        assertEquals("val v = 1 // mine\n", file.readText())
    }

    @Test
    fun `discarding the save leaves the other version on disk`() {
        val file = File(dir, "discard.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        panel.overwritePrompt = { _, _ -> OverwriteChoice.DISCARD }

        assertFalse(panel.saveScript())

        assertEquals("val v = 9 // theirs", file.readText())
        assertTrue(panel.documentTitle().startsWith("* "), "the buffer is still unsaved")
    }

    @Test
    fun `choosing save as keeps the original and rebinds the tab`() {
        val file = File(dir, "kept-original.kts").apply { writeText("val v = 1") }
        val elsewhere = File(dir, "copy-target.kts")
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        panel.overwritePrompt = { _, _ -> OverwriteChoice.SAVE_AS }
        panel.chooseSaveTarget = { elsewhere }

        assertTrue(panel.saveScript(), "the document was saved to the path the user chose")

        assertEquals("val v = 9 // theirs", file.readText())
        assertEquals("val v = 1 // mine\n", elsewhere.readText())
        assertEquals("copy-target.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `run after choosing save as on an externally changed file runs the new path`() {
        val file = File(dir, "run-changed.kts").apply { writeText("val v = 1") }
        val elsewhere = File(dir, "run-elsewhere.kts")
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        panel.overwritePrompt = { _, _ -> OverwriteChoice.SAVE_AS }
        panel.chooseSaveTarget = { elsewhere }

        panel.runCurrentScript()
        drainEdt()

        assertEquals("val v = 1 // mine\n", elsewhere.readText())
        assertEquals(listOf("val v = 1 // mine\n"), fake.scripts, "F5 must run after the Save As completes")
        assertEquals(elsewhere.absolutePath, fake.lastPath, "the run follows the rebinding")
    }

    @Test
    fun `closing after choosing save as on an externally changed file closes the tab`() {
        val file = File(dir, "close-changed.kts").apply { writeText("val v = 1") }
        val elsewhere = File(dir, "close-elsewhere.kts")
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        panel.overwritePrompt = { _, _ -> OverwriteChoice.SAVE_AS }
        panel.chooseSaveTarget = { elsewhere }
        panel.confirmClosePrompt = { CloseChoice.SAVE }

        assertTrue(panel.closeCurrentTab(), "a completed Save As must let the tab close")

        assertEquals("val v = 9 // theirs", file.readText())
        assertEquals("val v = 1 // mine\n", elsewhere.readText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle(), "closing the only tab leaves a fresh one")
    }

    @Test
    fun `a deleted file offers save as instead of silently recreating it`() {
        val file = File(dir, "vanished.kts").apply { writeText("val v = 1") }
        val replacement = File(dir, "rescued.kts")
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        assertTrue(file.delete())
        var sawDeleted = false
        panel.overwritePrompt = { _, deleted ->
            sawDeleted = deleted
            OverwriteChoice.SAVE_AS
        }
        panel.chooseSaveTarget = { replacement }

        panel.saveScript()

        assertTrue(sawDeleted, "a missing file is a different question from a changed one")
        assertEquals("val v = 1 // mine\n", replacement.readText())
        assertFalse(file.exists(), "the deleted file must not come back")
    }

    @Test
    fun `save copy as writes a copy and leaves the binding alone`() {
        val original = File(dir, "bound.kts").apply { writeText("val a = 1") }
        val copy = File(dir, "snapshot.kts")
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        panel.chooseSaveTarget = { copy }

        panel.saveCopyAs()

        assertEquals("val a = 2", copy.readText())
        assertEquals("val a = 1", original.readText(), "Save Copy As must not write the original")
        assertEquals("* bound.kts — KTS IDLE", panel.documentTitle(), "the buffer still has unsaved edits")

        panel.saveScript()
        assertEquals("val a = 2\n", original.readText(), "a later save still goes to the bound file")
    }

    /**
     * Ticket v4-01. `JFileChooser` in save mode hands back a `File` without checking whether
     * it exists, and `confirmOverwrite` deliberately skipped every path that was not the
     * tab's own — so "save as" onto yesterday's copy replaced it in silence.
     */
    @Test
    fun `saving onto an existing file asks before replacing it`() {
        val original = File(dir, "mine.kts").apply { writeText("val a = 1") }
        val target = File(dir, "yesterday.kts").apply { writeText("val old = 1") }
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        var asked = 0
        panel.replacePrompt = { file, _, _ ->
            asked++
            assertEquals("yesterday.kts", file.name)
            false
        }

        panel.saveScriptTo(target)

        assertEquals(1, asked, "an existing target must be confirmed once")
        assertEquals("val old = 1", target.readText(), "cancel must leave the other file alone")
        assertEquals("* mine.kts — KTS IDLE", panel.documentTitle(), "the tab stays where it was")
    }

    @Test
    fun `confirming the replacement writes and rebinds the tab`() {
        val original = File(dir, "mine.kts").apply { writeText("val a = 1") }
        val target = File(dir, "yesterday.kts").apply { writeText("val old = 1") }
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        panel.replacePrompt = { _, _, _ -> true }

        panel.saveScriptTo(target)

        assertEquals("val a = 2\n", target.readText())
        assertEquals("yesterday.kts — KTS IDLE", panel.documentTitle(), "the tab followed the save")
        assertEquals("val a = 1", original.readText(), "the old file is not the one being written")
    }

    @Test
    fun `a save to a path that does not exist yet asks nothing`() {
        val file = File(dir, "fresh.kts").apply { writeText("val a = 1") }
        val target = File(dir, "brand-new.kts")
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val a = 2")
        var asked = 0
        panel.replacePrompt = { _, _, _ -> asked++; true }

        panel.saveScriptTo(target)

        assertEquals(0, asked)
        assertEquals("val a = 2\n", target.readText())
    }

    /** The tab's own file is `confirmOverwrite`'s question, not this one's. */
    @Test
    fun `saving a document over its own file does not ask to replace it`() {
        val file = File(dir, "self.kts").apply { writeText("val a = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val a = 2")
        var asked = 0
        panel.replacePrompt = { _, _, _ -> asked++; true }

        assertTrue(panel.saveScript())

        assertEquals(0, asked)
        assertEquals("val a = 2\n", file.readText())
    }

    @Test
    fun `save copy as asks before replacing an existing copy`() {
        val original = File(dir, "bound.kts").apply { writeText("val a = 1") }
        val copy = File(dir, "snapshot.kts").apply { writeText("val previous = 1") }
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        panel.chooseSaveTarget = { copy }
        var verb: String? = null
        panel.replacePrompt = { _, said, _ ->
            verb = said
            false
        }

        panel.saveCopyAs()

        assertEquals("副本", verb, "the dialog says which action would replace the file")
        assertEquals("val previous = 1", copy.readText(), "cancel must not touch the copy")
        assertEquals("* bound.kts — KTS IDLE", panel.documentTitle())
    }

    /**
     * Ticket v4-04: the console's 「另存为…」 hands the transcript to the same overwrite guard
     * a script save uses — a console dump is still a file that can already exist.
     */
    @Test
    fun `saving the console writes its text behind the overwrite guard`() {
        val target = File(dir, "console.txt").apply { writeText("old") }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.chooseConsoleTarget = { target }
        onEdt { panel.consoleView().appendOutput("hello from the console\n") }
        var asked = 0
        panel.replacePrompt = { file, verb, _ ->
            asked++
            assertEquals("console.txt", file.name)
            assertEquals("另存控制台", verb)
            true
        }

        panel.saveConsoleAs()

        assertEquals(1, asked, "an existing file must be confirmed")
        assertTrue(target.readText().contains("hello from the console"), target.readText())
        assertTrue(panel.statusText().contains("已保存"), panel.statusText())
    }

    // ---- recent files -----------------------------------------------------

    @Test
    fun `recent files list the newest first and drop files that vanished`() {
        val settings = MemorySettings()
        val first = File(dir, "first.kts").apply { writeText("1") }
        val second = File(dir, "second.kts").apply { writeText("2") }
        val panel = panelWithStore(settings)

        panel.loadScript(first)
        panel.loadScript(second)

        // The label is "1 <absolute path>": the number is a position, the path is the identity
        // (ticket v5-10). Asserting on the path keeps this test about ordering, not formatting.
        assertEquals(
            listOf(second.absolutePath, first.absolutePath),
            panel.recentItems().map { it.text.substringAfter(' ') }
        )
        assertEquals(listOf("1", "2"), panel.recentItems().map { it.text.substringBefore(' ') })

        assertTrue(first.delete())
        var notice: String? = null
        panel.reportNotice = { notice = it }
        panel.recentItems().first { it.text.endsWith("first.kts") }.doClick()

        assertTrue(notice != null && "不存在" in notice, "clicking a missing file must say so: $notice")
        assertEquals(
            listOf(second.absolutePath),
            panel.recentItems().map { it.text.substringAfter(' ') }
        )
    }

    /**
     * Two scripts called `main.kts` in different directories used to be two identical menu
     * rows, distinguishable only by hovering for the tooltip. IDLE prints the absolute path;
     * that is the one piece of information a "recent files" list exists to carry.
     */
    @Test
    fun `two files with the same name are told apart by their directory`() {
        val settings = MemorySettings()
        val left = File(dir, "left/main.kts").apply { parentFile.mkdirs(); writeText("1") }
        val right = File(dir, "right/main.kts").apply { parentFile.mkdirs(); writeText("2") }
        val panel = panelWithStore(settings)

        panel.loadScript(left)
        panel.loadScript(right)

        val texts = panel.recentItems().map { it.text }
        assertEquals(2, texts.size)
        assertEquals(texts.toSet().size, texts.size, "two rows must not read the same: $texts")
        assertTrue(texts[0].contains(left.absolutePath) || texts[0].contains(right.absolutePath))
        assertTrue(texts[1].contains(left.absolutePath) || texts[1].contains(right.absolutePath))
    }

    /**
     * Twenty-one entries need twenty-one distinct leading numbers, which is exactly why IDLE's
     * table is `1234567890ABCDEFGHIJK` and not a decimal counter (tickets v5-09, v5-10).
     */
    @Test
    fun `the position numbers run 1 to 9 then 0 then A to K`() {
        val settings = MemorySettings()
        val panel = panelWithStore(settings)
        val files = (1..11).map { File(dir, "n$it.kts").apply { writeText("$it") } }

        files.forEach { panel.loadScript(it) }

        // Newest first, so the last file opened carries number 1.
        assertEquals(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "A"),
            panel.recentItems().map { it.text.substringBefore(' ') }
        )
    }

    @Test
    fun `an empty recent list says so without a number`() {
        val panel = panelWithStore(MemorySettings())

        assertEquals(listOf("（暂无）"), panel.recentItems().map { it.text })
    }

    // ---- when a save fails ------------------------------------------------

    @Test
    fun `a failed save reports the reason instead of claiming success`() {
        val file = File(dir, "readonly.kts").apply { writeText("old") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("new")
        assertTrue(file.setWritable(false))
        var reported: String? = null
        panel.reportError = { reported = it }
        try {
            assertFalse(panel.saveScript())
        } finally {
            file.setWritable(true)
        }

        assertTrue(reported != null && "无法保存" in reported, "the user has to learn why: $reported")
        assertTrue(panel.statusText().startsWith("保存失败"), panel.statusText())
        assertEquals("old", file.readText())
        assertEquals(listOf("readonly.kts"), dir.list()!!.filter { it.startsWith("readonly") }.sorted())
    }

    // ---- trailing whitespace on save --------------------------------------

    @Test
    fun `saving strips trailing whitespace from the document and can be undone`() {
        val panel = panelWithText("a = 1   \n")
        val file = panel.currentTab().file!!

        panel.saveScript()

        assertEquals("a = 1\n", file.readText())
        panel.editorView().undo()
        assertEquals("a = 1   \n", panel.scriptText(), "the cleanup must be an edit, not a write-time trick")
    }

    @Test
    fun `with the switch off saving keeps trailing whitespace`() {
        val panel = panelWithText("a = 1   \n")
        val file = panel.currentTab().file!!
        panel.trimOnSave = false

        panel.saveScript()

        assertEquals("a = 1   \n", file.readText())
    }

    // ---- line endings and encoding ----------------------------------------

    /**
     * ADR-0055 replaced "refuse every non-UTF-8 file" with one question. Answering no is still
     * a refusal, and a quiet one: the user just said so, so there is nothing to report.
     */
    @Test
    fun `cancelling the encoding question leaves the gbk file unopened`() {
        val file = File(dir, "gbk.kts")
        file.writeBytes("// 中文注释".toByteArray(charset("GBK")))
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        var asked = 0
        panel.encodingPrompt = { _, _ ->
            asked++
            false
        }
        var reported = ""
        panel.reportError = { reported = it }

        panel.loadScript(file)

        assertEquals(1, asked, "one question, not one per save")
        assertEquals(1, panel.tabCount(), "no tab may be created for a file that was not read")
        assertEquals("", panel.scriptText())
        assertEquals("", reported, "cancelling is an answer, not a failure")
        assertTrue("未打开" in panel.statusText(), panel.statusText())
    }

    @Test
    fun `a gbk file opens as gb18030 and is saved back byte for byte`() {
        val bytes = "// 中文注释\nval 名字 = 1".toByteArray(charset("GBK"))
        val file = File(dir, "gbk-open.kts").apply { writeBytes(bytes) }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        var offered: ScriptEncoding? = null
        panel.encodingPrompt = { _, fallback ->
            offered = fallback
            true
        }

        panel.loadScript(file)

        assertEquals(ScriptEncoding.GB18030, offered)
        assertEquals("// 中文注释\nval 名字 = 1", panel.scriptText())
        assertEquals(ScriptEncoding.GB18030, panel.currentTab().encoding)
        assertTrue("GB18030" in panel.statusText(), "the status bar has to name the encoding: ${panel.statusText()}")

        panel.saveScript()
        assertArrayEquals(bytes + "\n".toByteArray(charset("GB18030")), file.readBytes())
    }

    @Test
    fun `reopening a misread file as gb18030 reads it again without writing`() {
        // C2 80 is a GBK character and, byte for byte, valid UTF-8: 8% of the GBK space is, so
        // the probe cannot be right by construction and the menu is the way out (ADR-0055).
        val bytes = byteArrayOf(0xC2.toByte(), 0x80.toByte())
        val file = File(dir, "coincidence.kts").apply { writeBytes(bytes) }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)
        assertEquals(ScriptEncoding.UTF8, panel.currentTab().encoding)

        onEdt { panel.reopenAs(ScriptEncoding.GB18030) }

        assertEquals("\u8059", panel.scriptText())
        assertEquals(ScriptEncoding.GB18030, panel.currentTab().encoding)
        assertArrayEquals(bytes, file.readBytes(), "reopening is an interpretation, not a write")
        assertFalse(panel.currentTab().isDirty, "the buffer matches what the file decodes to")
    }

    @Test
    fun `converting a gb18030 document rewrites it as utf-8 in place`() {
        val file = File(dir, "old.kts").apply { writeBytes("val 名字 = 1".toByteArray(charset("GBK"))) }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.encodingPrompt = { _, _ -> true }
        panel.loadScript(file)

        onEdt { panel.convertToUtf8() }

        assertEquals("val 名字 = 1\n", file.readText())
        assertEquals(ScriptEncoding.UTF8, panel.currentTab().encoding)
        assertTrue("已转存为 UTF-8" in panel.statusText(), panel.statusText())
    }

    @Test
    fun `reopening over unsaved edits asks before dropping them`() {
        val file = File(dir, "gbk-dirty.kts").apply { writeBytes("val a = 1".toByteArray(charset("GBK"))) }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.encodingPrompt = { _, _ -> true }
        panel.loadScript(file)
        panel.setScriptText("val a = 2 // mine")
        var asked = false
        panel.confirmDiscardPrompt = {
            asked = true
            false
        }

        onEdt { panel.reopenAs(ScriptEncoding.GB18030) }

        assertTrue(asked, "a reopen replaces the buffer, so a dirty one has to be confirmed")
        assertEquals("val a = 2 // mine", panel.scriptText(), "a cancelled reopen must not touch the buffer")
    }

    /**
     * The entries are recomputed when 文件 opens; the test calls the same seam the listener
     * does. A blank document has nothing to reopen and nothing to convert; a UTF-8 file can be
     * re-read but is already UTF-8; a GB18030 file can be both.
     */
    @Test
    fun `the encoding entries follow the tab that is on screen`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val fileMenu = panel.menuBar.getMenu(0)
        val reopen = (0 until fileMenu.menuComponentCount)
            .mapNotNull { fileMenu.getMenuComponent(it) as? JMenu }
            .first { it.text == "以编码重新打开" }
        val convert = (0 until fileMenu.menuComponentCount)
            .mapNotNull { fileMenu.getMenuComponent(it) as? JMenuItem }
            .first { it.text == "转存为 UTF-8" }

        panel.refreshEncodingMenu()
        assertFalse(reopen.isEnabled, "a blank document has no file to re-read")
        assertFalse(convert.isEnabled)

        panel.loadScript(File(dir, "plain.kts").apply { writeText("val a = 1") })
        panel.refreshEncodingMenu()
        assertTrue(reopen.isEnabled)
        assertFalse(convert.isEnabled, "a UTF-8 document has nothing to convert")

        panel.encodingPrompt = { _, _ -> true }
        // The text has to be Chinese: pure ASCII is valid GBK *and* valid UTF-8, so a file of
        // it would open as UTF-8 without a question and this assertion would pass for the
        // wrong reason.
        panel.loadScript(File(dir, "gbk-menu.kts").apply { writeBytes("val 名字 = 1".toByteArray(charset("GBK"))) })
        panel.refreshEncodingMenu()
        assertTrue(convert.isEnabled)
    }

    @Test
    fun `saving a crlf file keeps every break crlf`() {
        val panel = panelWithText("val a = 1\r\nval b = 2\r\n", name = "crlf.kts")
        val file = panel.currentTab().file!!

        panel.setScriptText("val a = 1\nval b = 2\nval c = 3")
        panel.saveScript()

        assertEquals("val a = 1\r\nval b = 2\r\nval c = 3\r\n", file.readText())
    }

    @Test
    fun `saving an lf file adds the missing final newline`() {
        val panel = panelWithText("val a = 1", name = "lf.kts")
        val file = panel.currentTab().file!!

        panel.saveScript()

        assertEquals("val a = 1\n", file.readText())
        assertEquals("val a = 1\n", panel.scriptText(), "the buffer has to match what was written")
    }

    @Test
    fun `opening a file with mixed line endings says so in the status bar`() {
        val file = File(dir, "mixed.kts").apply { writeText("val a = 1\nval b = 2\r\n") }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        onEdt { panel.loadScript(file) }

        assertTrue("混合行尾" in panel.statusText(), panel.statusText())
        assertTrue("CRLF" in panel.statusText(), "the message must name what a save will write")
    }

    @Test
    fun `a file with one convention opens without a line-ending warning`() {
        val file = File(dir, "lf.kts").apply { writeText("val a = 1\n") }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        onEdt { panel.loadScript(file) }

        assertEquals("已打开 lf.kts · UTF-8", panel.statusText())
    }

    // ---- a file deleted underneath the window -----------------------------

    @Test
    fun `a deleted file is reported instead of being silently recreated`() {
        val panel = panelWithText("val a = 1\n", name = "gone.kts")
        panel.currentTab().file!!.delete()
        var asked = 0
        panel.fileDeletedPrompt = { asked++; DeletedChoice.KEEP }

        panel.checkExternalChanges()

        assertEquals(1, asked)
        assertEquals("val a = 1\n", panel.scriptText(), "keeping must not touch the buffer")

        panel.checkExternalChanges()
        assertEquals(1, asked, "keeping is an answer; do not ask again")
    }

    @Test
    fun `closing a deleted file's tab does it without asking to save a clean document`() {
        val panel = panelWithText("val a = 1\n", name = "gone.kts")
        panel.currentTab().file!!.delete()
        panel.fileDeletedPrompt = { DeletedChoice.CLOSE }

        panel.checkExternalChanges()

        assertEquals(1, panel.tabCount(), "the last tab is replaced by a blank one")
        assertEquals("", panel.scriptText())
    }

    // ---- a vanished script leaves the recent menu -------------------------

    @Test
    fun `a vanished script is gone from the recent menu on the next window`() {
        val settings = MemorySettings()
        val first = File(dir, "first.kts").apply { writeText("1") }
        panelWithStore(settings).loadScript(first)
        assertTrue(first.delete())

        val reopened = panelWithStore(settings)

        assertTrue(
            reopened.recentItems().none { it.text.endsWith("first.kts") },
            "a deleted script must not keep a place: ${reopened.recentItems().map { it.text }}"
        )
    }

    @Test
    fun `reopening a bom file as utf-8 leaves no invisible character in the buffer`() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "val a = 1".toByteArray(Charsets.UTF_8)
        val file = File(dir, "bom-panel.kts").apply { writeBytes(bytes) }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        onEdt { panel.loadScript(file) }
        assertEquals(ScriptEncoding.UTF8_BOM, panel.currentTab().encoding)

        onEdt { panel.reopenAs(ScriptEncoding.UTF8) }

        assertEquals("val a = 1", panel.scriptText())
        assertFalse(panel.scriptText().contains('\uFEFF'))
        assertEquals(ScriptEncoding.UTF8, panel.currentTab().encoding)
        assertTrue("UTF-8" in panel.encodingText(), panel.encodingText())
        assertArrayEquals(bytes, file.readBytes(), "reopening is a read, not a write")

        onEdt { panel.reopenAs(ScriptEncoding.UTF8_BOM) }

        assertEquals("val a = 1", panel.scriptText())
        assertEquals(ScriptEncoding.UTF8_BOM, panel.currentTab().encoding)
    }

}
