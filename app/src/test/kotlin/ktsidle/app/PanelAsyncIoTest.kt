package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.charset.Charset

/**
 * Asynchronous file IO at the window level (ADR-0058). Every case drives the IO executor by
 * hand so it can assert what the window shows while IO is in flight and choose when each
 * completion lands.
 */
class PanelAsyncIoTest : PanelFixture() {

    private fun panel(io: ManualExecutor, fake: FakeSession = session()): KtsIdlePanel =
        KtsIdlePanel(fake, direct, documentIo = DocumentIo(io))

    private fun loadNow(panel: KtsIdlePanel, io: ManualExecutor, file: File) {
        onEdt { panel.loadScript(file) }
        onEdt { io.runAll() }
    }

    @Test
    fun `opening shows progress while the read is in flight and binds the tab on completion`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "slow.kts").apply { writeText("val a = 1\n") }

        onEdt { panel.loadScript(file) }

        assertEquals(1, io.pending())
        assertEquals("正在打开 slow.kts…", statusLine(panel))
        assertEquals("", onEdt { panel.scriptText() }, "the tab must not show content before the read finished")

        onEdt { io.runNext() }

        assertEquals("已打开 slow.kts · UTF-8", statusLine(panel))
        assertEquals("val a = 1\n", onEdt { panel.scriptText() })
        assertEquals(1, onEdt { panel.tabCount() })
    }

    @Test
    fun `two opens of the same file in flight end with one bound tab`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "twice.kts").apply { writeText("val x = 2\n") }

        onEdt {
            panel.loadScript(file)
            panel.loadScript(file)
        }
        assertEquals(2, io.pending())

        onEdt { io.runNext() }
        val first = onEdt { panel.currentTab() }
        assertTrue(first.isBoundTo(file))
        onEdt { io.runNext() }

        assertEquals(1, onEdt { panel.tabCount() }, "the second completion must reuse the bound tab")
        assertTrue(onEdt { panel.currentTab() } === first, "the already-bound tab stays selected")
    }

    @Test
    fun `a legacy encoded file asks once and the second read also runs in the background`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val text = "val 答案 = 1\n"
        val file = File(dir, "legacy.kts").apply { writeBytes(text.toByteArray(Charset.forName("GB18030"))) }
        var asked = 0
        var offered: ScriptEncoding? = null
        panel.encodingPrompt = { _, fallback ->
            asked++
            offered = fallback
            true
        }

        onEdt { panel.loadScript(file) }
        onEdt { io.runNext() }

        assertEquals(1, asked)
        assertEquals(ScriptEncoding.GB18030, offered)
        assertEquals(1, io.pending(), "accepting the fallback submits a second background read")
        assertEquals("正在打开 legacy.kts…", statusLine(panel))
        assertEquals(1, onEdt { panel.tabCount() }, "no tab appears until the fallback read succeeds")

        onEdt { io.runNext() }

        assertEquals(text, onEdt { panel.scriptText() })
        assertEquals(ScriptEncoding.GB18030, onEdt { panel.currentTab().encoding })
        assertEquals("已打开 legacy.kts · GB18030", statusLine(panel))
    }

    @Test
    fun `typing into the placeholder while a file loads makes the completion open a new tab`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "late.kts").apply { writeText("val fromDisk = 1\n") }

        onEdt { panel.loadScript(file) }
        onEdt { panel.setScriptText("val typed = 2\n") }
        onEdt { io.runNext() }

        assertEquals(2, onEdt { panel.tabCount() })
        assertTrue(onEdt { panel.currentTab().isBoundTo(file) })
        assertEquals("val fromDisk = 1\n", onEdt { panel.scriptText() })
        onEdt { panel.selectTab(0) }
        assertEquals("val typed = 2\n", onEdt { panel.scriptText() })
    }

    @Test
    fun `reloading restores the status line when the user typed during the read and keeps the typing`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "reload.kts").apply { writeText("val old = 1\n") }
        loadNow(panel, io, file)
        val before = statusLine(panel)
        file.writeText("val newer = 2\n")
        panel.externalChangePrompt = { ExternalChangeChoice.RELOAD }

        onEdt { panel.checkExternalChanges() }
        assertEquals("正在打开 reload.kts…", statusLine(panel))
        assertEquals(1, io.pending())

        onEdt { panel.setScriptText("val typed = 3\n") }
        onEdt { io.runNext() }

        assertEquals("val typed = 3\n", onEdt { panel.scriptText() }, "the newer typing must win over the read")
        assertTrue(onEdt { panel.currentTab().isDirty })
        assertEquals(before, statusLine(panel))
    }

    @Test
    fun `closing the tab while a reload is in flight drops the result and undoes the opening status`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "vanish.kts").apply { writeText("val old = 1\n") }
        loadNow(panel, io, file)
        file.writeText("val newer = 2\n")
        panel.externalChangePrompt = { ExternalChangeChoice.RELOAD }

        onEdt { panel.checkExternalChanges() }
        onEdt { panel.closeCurrentTab() }
        onEdt { io.runNext() }

        assertEquals(1, onEdt { panel.tabCount() }, "closing a clean tab leaves one blank placeholder")
        assertEquals("", onEdt { panel.scriptText() }, "the stale read must not fill the new placeholder")
        assertFalse("正在打开" in statusLine(panel), "the abandoned opening status must not stay on screen")
    }

    @Test
    fun `reopen as another encoding runs in the background and updates the tab when it lands`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "reopen.kts").apply { writeText("val ascii = 1\n") }
        loadNow(panel, io, file)

        onEdt { panel.reopenAs(ScriptEncoding.GB18030) }

        assertEquals("正在打开 reopen.kts…", statusLine(panel))
        assertEquals(1, io.pending())

        onEdt { io.runNext() }

        assertEquals(ScriptEncoding.GB18030, onEdt { panel.currentTab().encoding })
        assertEquals("已打开 reopen.kts · GB18030", statusLine(panel))
        assertEquals("val ascii = 1\n", onEdt { panel.scriptText() })
    }

    // ---- writing -------------------------------------------------------------

    @Test
    fun `saving shows progress while the write is in flight and commits when it lands`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "save.kts").apply { writeText("val a = 1\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val b = 2\n") }

        var accepted = false
        onEdt { accepted = panel.saveScript() }

        assertTrue(accepted, "a save with no prompt is accepted immediately")
        assertEquals(1, io.pending())
        assertEquals("正在保存 save.kts…", statusLine(panel))
        assertEquals("val a = 1\n", file.readText(), "the disk must still hold the old text")
        assertTrue(onEdt { panel.currentTab().isDirty })

        onEdt { io.runNext() }

        assertEquals("已保存 save.kts", statusLine(panel))
        assertEquals("val b = 2\n", file.readText())
        assertFalse(onEdt { panel.currentTab().isDirty })
    }

    @Test
    fun `typing during a save keeps the new edits and saves only the snapshot`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "typing.kts").apply { writeText("val a = 1\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val one = 1") }

        onEdt { panel.saveScript() }
        onEdt { panel.setScriptText("val two = 2") }
        onEdt { io.runNext() }

        assertEquals("val one = 1\n", file.readText(), "the write carries the snapshot, not the new typing")
        assertEquals("val two = 2", onEdt { panel.scriptText() }, "no trailing newline may be forced onto newer typing")
        assertEquals("val one = 1\n", onEdt { panel.currentTab().savedText })
        assertTrue(onEdt { panel.currentTab().isDirty })
    }

    @Test
    fun `a stale save completion is dropped in favour of the newer request`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "twice-save.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)

        onEdt { panel.setScriptText("first") }
        onEdt { panel.saveScript() }
        onEdt { panel.setScriptText("second") }
        onEdt { panel.saveScript() }
        assertEquals(2, io.pending())

        onEdt { io.runNext() }

        assertEquals("first\n", file.readText(), "the first write did land")
        assertEquals("正在保存 twice-save.kts…", statusLine(panel), "the stale completion must not commit status")
        assertEquals("second", onEdt { panel.scriptText() })
        assertTrue(onEdt { panel.currentTab().isDirty })

        onEdt { io.runNext() }

        assertEquals("second\n", file.readText())
        assertEquals("已保存 twice-save.kts", statusLine(panel))
        assertFalse(onEdt { panel.currentTab().isDirty })
    }

    @Test
    fun `a failed write reports the failure and leaves the binding and dirty state alone`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val folder = File(dir, "gone").apply { mkdirs() }
        val file = File(folder, "fail.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("changed") }
        var reported: String? = null
        panel.reportError = { reported = it }
        // Deleting the folder also makes the file's stamp differ; answer the overwrite question
        // so this case reaches the write itself instead of blocking on a modal dialog.
        panel.overwritePrompt = { _, _ -> OverwriteChoice.OVERWRITE }
        folder.deleteRecursively()

        onEdt { panel.saveScript() }
        assertEquals("正在保存 fail.kts…", statusLine(panel))
        onEdt { io.runNext() }

        assertTrue(reported != null, "the write failure must be reported")
        assertTrue("失败" in statusLine(panel), statusLine(panel))
        assertEquals("changed", onEdt { panel.scriptText() })
        assertEquals("old\n", onEdt { panel.currentTab().savedText })
        assertTrue(onEdt { panel.currentTab().isDirty })
    }

    @Test
    fun `save copy as and save console as run on the io thread and update status on completion`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "source.kts").apply { writeText("val a = 1\n") }
        loadNow(panel, io, file)
        val copy = File(dir, "copy-target.kts")
        panel.chooseSaveTarget = { copy }
        onEdt { panel.saveCopyAs() }

        assertEquals("正在保存 copy-target.kts…", statusLine(panel))
        assertFalse(copy.exists())
        onEdt { io.runNext() }

        assertEquals("val a = 1\n", copy.readText())
        assertEquals("已复制到 copy-target.kts", statusLine(panel))
        assertTrue(onEdt { panel.currentTab().isBoundTo(file) })

        val transcript = File(dir, "console.txt")
        panel.chooseConsoleTarget = { transcript }
        onEdt { panel.consoleView().appendOutput("hello\n") }
        onEdt { panel.saveConsoleAs() }

        assertEquals("正在保存 console.txt…", statusLine(panel))
        assertFalse(transcript.exists())
        onEdt { io.runNext() }

        assertTrue(transcript.readText().contains("hello"), transcript.readText())
        assertTrue("已保存" in statusLine(panel), statusLine(panel))
    }

    @Test
    fun `convert to utf8 writes in the background and reports the conversion on completion`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val text = "val 答案 = 1\n"
        val file = File(dir, "legacy-save.kts").apply { writeBytes(text.toByteArray(Charset.forName("GB18030"))) }
        panel.encodingPrompt = { _, _ -> true }
        loadNow(panel, io, file)

        onEdt { panel.convertToUtf8() }

        assertEquals("正在保存 legacy-save.kts…", statusLine(panel))
        assertEquals(1, io.pending())
        onEdt { io.runNext() }

        assertEquals(text, file.readText(Charsets.UTF_8))
        assertEquals(ScriptEncoding.UTF8, onEdt { panel.currentTab().encoding })
        assertEquals("已转存为 UTF-8：legacy-save.kts", statusLine(panel))
    }

    // ---- continuations (ticket 04) -------------------------------------------

    @Test
    fun `F5 on a dirty document waits for the save before starting the run`() {
        val io = ManualExecutor()
        val fake = session(stdout = "ran\n")
        val panel = panel(io, fake)
        val file = File(dir, "run.kts").apply { writeText("val old = 1\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val newer = 2\n") }

        onEdt { panel.runCurrentScript() }

        assertEquals(1, io.pending())
        assertTrue(fake.scripts.isEmpty(), "the run must not start before the save lands")
        assertEquals("正在保存 run.kts…", statusLine(panel))

        onEdt { io.runNext() }

        assertEquals("val newer = 2\n", file.readText())
        assertEquals(listOf("val newer = 2\n"), fake.scripts)
        assertEquals(file.absolutePath, fake.lastPath)
    }

    @Test
    fun `F5 on an untitled document writes the scratch file before the run starts`() {
        val io = ManualExecutor()
        val fake = session()
        val panel = panel(io, fake)
        val order = mutableListOf<String>()
        val scratch = File(dir, "scratch.kts")
        panel.scratchProvider = { source ->
            order += "scratch"
            scratch.writeText(source)
            scratch
        }
        fake.interact = { order += "run" }
        onEdt { panel.setScriptText("println(1)") }

        onEdt { panel.runCurrentScript() }

        assertEquals(1, io.pending())
        assertTrue(order.isEmpty(), "neither the scratch write nor the run may happen before the job runs")
        assertEquals("正在保存 temp.kts…", statusLine(panel))

        onEdt { io.runNext() }

        assertEquals(listOf("scratch", "run"), order)
        assertEquals(scratch.absolutePath, fake.lastPath)
        assertEquals("", onEdt { panel.currentTab().file?.path ?: "" }, "the document stays untitled")
    }

    @Test
    fun `closing a dirty tab waits for its save and closes on the completion`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "close.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        val tab = onEdt { panel.currentTab() }
        onEdt { panel.setScriptText("changed") }
        panel.confirmClosePrompt = { CloseChoice.SAVE }

        var closedNow = true
        onEdt { closedNow = panel.closeTab(tab) }

        assertFalse(closedNow, "with a real IO thread the tab is not closed yet")
        assertEquals(1, io.pending())
        assertTrue(onEdt { panel.currentTab() } === tab, "the tab stays on screen while its save is in flight")

        onEdt { io.runNext() }

        assertEquals("changed\n", file.readText())
        assertFalse(onEdt { panel.currentTab() } === tab, "the saved tab closes once the write lands")
        assertEquals("", onEdt { panel.scriptText() }, "closing the last tab leaves a blank placeholder")
    }

    @Test
    fun `quit waits for the save and fires onCloseReady only after success`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "quit.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("quit change") }
        panel.confirmClosePrompt = { CloseChoice.SAVE }
        var ready = 0
        panel.onCloseReady = { ready++ }

        var immediate = true
        onEdt { immediate = panel.confirmQuit() }

        assertFalse(immediate)
        assertEquals(0, ready)
        assertEquals(1, io.pending())
        assertTrue(onEdt { panel.currentTab().isDirty })

        onEdt { io.runNext() }

        assertEquals(1, ready)
        assertEquals("quit change\n", file.readText())
        assertFalse(onEdt { panel.currentTab().isDirty })
    }

    @Test
    fun `new on a dirty untitled document waits for its save before opening the blank tab`() {
        val io = ManualExecutor()
        val panel = panel(io)
        onEdt { panel.setScriptText("keep me") }
        val target = File(dir, "named.kts")
        panel.chooseSaveTarget = { target }

        onEdt { panel.newScript() }

        assertEquals(1, io.pending())
        assertEquals(1, onEdt { panel.tabCount() })
        assertEquals("正在保存 named.kts…", statusLine(panel))

        onEdt { io.runNext() }

        assertEquals("keep me\n", target.readText())
        assertEquals(2, onEdt { panel.tabCount() })
        assertEquals("", onEdt { panel.scriptText() })
    }

    @Test
    fun `run with arguments opens its dialog only after the save has finished`() {
        val io = ManualExecutor()
        val fake = session()
        val panel = panel(io, fake)
        val file = File(dir, "args.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val a = 1\n") }
        val events = mutableListOf<String>()
        panel.argumentsPrompt = { _, _ ->
            events += "prompt"
            null
        }

        onEdt { panel.runWithArguments() }

        assertEquals(1, io.pending())
        assertTrue(events.isEmpty(), "the dialog must wait for the save")
        assertTrue(fake.scripts.isEmpty())

        onEdt { io.runNext() }

        assertEquals("val a = 1\n", file.readText())
        assertEquals(listOf("prompt"), events)
        assertTrue(fake.scripts.isEmpty(), "cancelling the dialog still cancels the run")
    }

    @Test
    fun `check waits for the save and checks the saved text`() {
        val io = ManualExecutor()
        val fake = session()
        val panel = panel(io, fake)
        val file = File(dir, "check.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val checked = 1\n") }

        onEdt { panel.checkCurrentScript() }

        assertEquals(1, io.pending())
        assertTrue(fake.checks.isEmpty())

        onEdt { io.runNext() }

        assertEquals("val checked = 1\n", file.readText())
        assertEquals(1, fake.checks.size)
        assertEquals("val checked = 1\n" to file.absolutePath, fake.checks.single())
    }

    @Test
    fun `closing an untitled tab deletes its scratch file on the io thread`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val scratch = File(dir, "scratch-close.kts")
        panel.scratchProvider = { source -> scratch.writeText(source); scratch }
        onEdt { panel.setScriptText("println(1)") }
        onEdt { panel.runCurrentScript() }
        onEdt { io.runNext() }
        assertTrue(scratch.exists())
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        onEdt { panel.closeCurrentTab() }

        assertEquals(1, io.pending(), "deleting the scratch file is an IO job too")
        assertTrue(scratch.exists())
        onEdt { io.runNext() }

        assertFalse(scratch.exists())
    }

    @Test
    fun `a hit on a file that is not open reveals its line once the read creates the tab`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val target = File(dir, "hit.kts").apply { writeText("one\ntwo") }

        onEdt { panel.openHit(FileHit(target, 2, 2, "two")) }
        assertEquals(1, io.pending(), "opening the hit's file is a background read")
        onEdt { io.runNext() }

        assertTrue(onEdt { panel.currentTab().isBoundTo(target) })
        assertEquals("one\ntwo", onEdt { panel.scriptText() })
        assertTrue(onEdt { panel.positionText() }.startsWith("行 2"), onEdt { panel.positionText() })
    }

    @Test
    fun `a close waiting on a superseded save finishes when the newer save lands`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "chain.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        val tab = onEdt { panel.currentTab() }
        onEdt { panel.setScriptText("first") }
        panel.confirmClosePrompt = { CloseChoice.SAVE }

        var closedNow = true
        onEdt { closedNow = panel.closeTab(tab) }
        assertFalse(closedNow)
        assertEquals(1, io.pending())

        onEdt { panel.setScriptText("second") }
        onEdt { panel.saveScript() }
        assertEquals(2, io.pending())

        onEdt { io.runNext() }
        assertTrue(onEdt { panel.currentTab() === tab }, "the stale write is not the end of the close action")

        onEdt { io.runNext() }

        assertFalse(onEdt { panel.currentTab() === tab }, "the close continuation follows the latest save")
        assertEquals("second\n", file.readText())
    }

    @Test
    fun `reload reads with the encoding captured when it was requested`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "encoding-snapshot.kts").apply { writeText("val a = 1\n") }
        loadNow(panel, io, file)
        file.writeText("val b = 2\n")
        panel.externalChangePrompt = { ExternalChangeChoice.RELOAD }

        onEdt { panel.checkExternalChanges() }
        onEdt { panel.currentTab().encoding = ScriptEncoding.GB18030 }
        onEdt { io.runNext() }

        assertEquals(ScriptEncoding.UTF8, onEdt { panel.currentTab().encoding })
        assertEquals("val b = 2\n", onEdt { panel.scriptText() })
    }

    @Test
    fun `a closed scratch run does not delete the file a newer untitled run is using`() {
        val io = ManualExecutor()
        val fake = session(stdout = "ran\n")
        val panel = panel(io, fake)
        val scratch = File(dir, "shared-scratch.kts")
        panel.scratchProvider = { source -> scratch.writeText(source); scratch }
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        onEdt { panel.setScriptText("first") }
        onEdt { panel.runCurrentScript() }
        assertEquals(1, io.pending())
        onEdt { panel.closeCurrentTab() }

        onEdt { panel.setScriptText("second") }
        onEdt { panel.runCurrentScript() }
        assertEquals(2, io.pending())

        onEdt { io.runNext() }
        onEdt { io.runNext() }

        assertTrue(scratch.exists(), "the newer run's scratch file must survive the stale cleanup")
        assertEquals("second", scratch.readText())
        assertEquals(listOf("second"), fake.scripts)
    }

    @Test
    fun `opening a file reuses a blank untitled tab even when another named tab exists`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val first = File(dir, "named.kts").apply { writeText("val a = 1\n") }
        val second = File(dir, "second.kts").apply { writeText("val b = 2\n") }
        onEdt { panel.loadScript(first) }
        onEdt { panel.newScript() }
        assertEquals(2, onEdt { panel.tabCount() })

        onEdt { panel.loadScript(second) }

        assertEquals(2, onEdt { panel.tabCount() }, "the blank placeholder must be filled, not left beside a third tab")
        assertTrue(onEdt { panel.currentTab().isBoundTo(second) })
    }

    // ---- audit regressions (ADR-0061) ---------------------------------------

    @Test
    fun `a read during a save does not take the save completion`() {
        val io = ManualExecutor()
        val fake = session(stdout = "ran\n")
        val panel = panel(io, fake)
        val file = File(dir, "both.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("new\n") }
        panel.confirmDiscardPrompt = { true }

        onEdt { panel.runCurrentScript() }
        assertEquals(1, io.pending())
        onEdt { panel.reopenAs(ScriptEncoding.UTF8) }
        assertEquals(2, io.pending(), "a read is its own job, not a replacement for the write token")

        onEdt { io.runNext() }

        assertEquals("new\n", file.readText())
        assertEquals(listOf("new\n"), fake.scripts, "the run waits on the save, not on the read started later")
    }

    @Test
    fun `typing during a close save asks again instead of closing`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "close-typing.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        val tab = onEdt { panel.currentTab() }
        onEdt { panel.setScriptText("first") }
        panel.confirmClosePrompt = { CloseChoice.SAVE }

        onEdt { panel.closeTab(tab) }
        assertEquals(1, io.pending())
        onEdt { panel.setScriptText("typed after close") }
        onEdt { io.runNext() }

        assertTrue(onEdt { panel.currentTab() === tab }, "newer text must not be dropped by closing the tab")
        assertEquals(1, io.pending(), "the still-dirty tab is being saved again")
        onEdt { io.runNext() }

        assertFalse(onEdt { panel.currentTab() === tab })
        assertEquals("typed after close\n", file.readText())
    }

    @Test
    fun `cancelling a second close cancels the first chain's pending save`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "close-cancel.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("changed") }
        var choice = CloseChoice.SAVE
        panel.confirmClosePrompt = { choice }
        var ready = 0
        panel.onCloseReady = { ready++ }

        assertFalse(onEdt { panel.confirmQuit() })
        assertEquals(1, io.pending())
        choice = CloseChoice.CANCEL
        assertFalse(onEdt { panel.confirmQuit() })

        onEdt { io.runNext() }

        assertEquals(0, ready, "the cancelled second close must silence the first chain's continuation")
        assertTrue(onEdt { panel.currentTab().isBoundTo(file) }, "the window was not closed")
    }

    @Test
    fun `the stamp recorded by an open is the one taken with the read`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "raced.kts").apply { writeText("one\n") }

        onEdt { panel.loadScript(file) }
        assertTrue(io.runNext(), "the read ran on the worker thread; its completion is still queued")
        file.writeText("two\n")
        drainEdt()

        var asked = 0
        panel.externalChangePrompt = { asked++ ; ExternalChangeChoice.KEEP }
        onEdt { panel.checkExternalChanges() }

        assertEquals(1, asked, "the bytes read were 'one', so the later 'two' is an external change")
    }

    @Test
    fun `our own save landing is not treated as an external change`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "own-save.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("changed") }
        onEdt { panel.saveScript() }
        assertEquals(1, io.pending())
        // The disk changes while our own write is still queued; the check must not mistake
        // that for a third-party edit (ADR-0061).
        file.writeText("someone else\n")
        var asked = 0
        panel.externalChangePrompt = { asked++ ; ExternalChangeChoice.KEEP }
        onEdt { panel.checkExternalChanges() }

        assertEquals(0, asked, "our own write is in flight, so the disk is not someone else's")
        onEdt { io.runNext() }
        assertEquals("changed\n", file.readText())
    }

    @Test
    fun `convert to utf8 through save as writes the new file in utf8`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val text = "val 答案 = 1\n"
        val file = File(dir, "legacy-as.kts").apply { writeBytes(text.toByteArray(Charset.forName("GB18030"))) }
        panel.encodingPrompt = { _, _ -> true }
        loadNow(panel, io, file)
        val other = File(dir, "converted-as.kts")
        panel.chooseSaveTarget = { other }
        file.writeText("someone else\n")
        panel.overwritePrompt = { _, _ -> OverwriteChoice.SAVE_AS }

        onEdt { panel.convertToUtf8() }
        assertEquals(1, io.pending())
        onEdt { io.runNext() }

        assertEquals(text, other.readText(Charsets.UTF_8))
        assertEquals(ScriptEncoding.UTF8, onEdt { panel.currentTab().encoding })
        assertTrue("已转存为 UTF-8" in statusLine(panel), statusLine(panel))
    }

    @Test
    fun `opening a document prepares the session with its stored arguments`() {
        val settings = MemorySettings()
        val file = File(dir, "args-open.kts").apply { writeText("println(1)\n") }
        RunArguments(settings).remember(file, "--flag value")
        val fake = session()
        val panel = KtsIdlePanel(
            fake,
            direct,
            RunArguments(settings),
            StandardInput(settings),
            documentIo = DocumentIo(direct)
        )

        onEdt { panel.loadScript(file) }

        assertEquals(file.absolutePath to listOf("--flag", "value"), fake.prepared)
    }
}
