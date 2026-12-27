package ktsidle.app

import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import ktsidle.core.ExecutionResult
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.Executor

/**
 * What a document is before it is a file: the tab strip, the untitled buffer, the undo
 * history each tab owns, and what closing a tab or the window asks first (ADR-0033).
 */
class PanelDocumentsTest : PanelFixture() {

    // ---- the first tab, and the second one --------------------------------

    @Test
    fun `starts with an empty untitled script`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        assertEquals("", panel.consoleText())
    }

    @Test
    fun `opening a path that does not exist says so and keeps the blank tab`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val errors = mutableListOf<String>()
        panel.reportError = { errors += it }
        val tabsBefore = panel.tabCount()

        panel.loadScript(File(dir, "missing.kts"))

        assertEquals(tabsBefore, panel.tabCount())
        assertEquals(1, errors.size, errors.toString())
        assertTrue("missing.kts" in errors.single(), errors.single())
        assertTrue("missing.kts" in panel.statusText(), panel.statusText())
        assertEquals("", panel.scriptText())
    }

    @Test
    fun `an untitled document runs through the scratch file instead of asking for a name`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        val scratch = File(dir, "temp.kts")
        panel.scratchProvider = { source ->
            scratch.writeText(source)
            scratch
        }
        var askedForName = false
        panel.chooseSaveTarget = {
            askedForName = true
            null
        }
        panel.setScriptText("println(\"quick\")")

        panel.runCurrentScript()
        drainEdt()

        assertFalse(askedForName, "F5 on an empty document must not open Save As")
        assertEquals("println(\"quick\")", scratch.readText(), "__FILE__ has to point at real contents")
        assertEquals(listOf("println(\"quick\")"), fake.scripts)
        assertTrue(panel.documentTitle().startsWith("* 未命名"), panel.documentTitle())
        assertTrue(panel.sessionText().contains("temp.kts"), panel.sessionText())
    }

    @Test
    fun `when the scratch file cannot be written the save prompt comes back`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        val notices = mutableListOf<String>()
        panel.reportNotice = { notices += it }
        panel.scratchProvider = { throw java.io.IOException("目录只读") }
        panel.chooseSaveTarget = { null }
        panel.setScriptText("println(1)")

        panel.runCurrentScript()

        assertEquals("请先保存后再运行", panel.statusText())
        assertTrue(fake.scripts.isEmpty(), "nothing may run from a path that was never written")
        assertTrue(notices.single().contains("临时文件"), notices.single())
    }

    @Test
    fun `new script clears the current file but keeps the console history`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(session(stdout = "ok\n"), direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)
        panel.runCurrentScript()
        drainEdt()

        panel.newScript()

        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        assertTrue(panel.consoleText().contains("ok"))
    }

    @Test
    fun `a new tab starts empty and leaves the first one alone`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)
        panel.setScriptText("val a = 1")

        panel.newScript()

        assertEquals(2, panel.tabCount())
        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())

        panel.selectTab(0)
        assertEquals("val a = 1", panel.scriptText(), "the first document must survive a new tab")
    }

    @Test
    fun `new tab on the blank one just says so`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        panel.newScript()

        assertEquals(1, panel.tabCount(), "a second blank page shows nothing the first one does not")
        assertEquals("已有一个空白文档", panel.statusText())
    }

    @Test
    fun `a nameless document with work must be named before a second one opens`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val kept = 1")
        panel.chooseSaveTarget = { null }

        panel.newScript()

        assertEquals(1, panel.tabCount())
        assertEquals("val kept = 1", panel.scriptText(), "cancel must not cost the work")
        assertEquals("未命名文档只能有一个：请先为它命名", panel.statusText())
    }

    @Test
    fun `naming it first is what buys the second tab`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val kept = 1")
        panel.chooseSaveTarget = { File(dir, "kept.kts") }

        panel.newScript()

        assertEquals(2, panel.tabCount())
        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        panel.selectTab(0)
        assertEquals("kept.kts — KTS IDLE", panel.documentTitle())
        assertEquals("val kept = 1\n", panel.scriptText(), "the buffer now matches the file it was saved to")
    }

    @Test
    fun `closing an untitled tab deletes the scratch file it borrowed`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val scratch = File(dir, "borrowed.kts")
        panel.scratchProvider = { source -> scratch.apply { writeText(source) } }
        panel.setScriptText("val gone = 1")
        panel.runCurrentScript()
        drainEdt()
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        panel.closeTab(panel.currentTab())

        assertFalse(scratch.exists(), "the scratch file outlived the document that borrowed it")
        assertEquals(1, panel.tabCount(), "closing the only tab still leaves a blank document")
    }

    @Test
    fun `a scratch file stays while a run still needs it`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
        val scratch = File(dir, "in-flight.kts")
        panel.scratchProvider = { source -> scratch.apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        assertTrue(panel.isBusy, "a queued run should leave the panel busy")
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        panel.closeTab(panel.currentTab())

        assertTrue(scratch.exists(), "deleting the source mid-compile would fail the run")
    }

    // ---- quitting asks about running scripts and dirty tabs ---------------

    /**
     * Ticket v4-02: closing the window while a script ran used to kill it without a word.
     * `confirmCloseAll` only looked at dirty tabs, and the shutdown hook closes the session
     * unconditionally.
     */
    @Test
    fun `quitting while a script runs asks first and a cancel keeps the window`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
        panel.scratchProvider = { source -> File(dir, "quitting.kts").apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        assertTrue(panel.isBusy, "the run is queued, so the panel is busy")
        var asked = 0
        panel.quitRunningPrompt = { asked++; false }

        assertFalse(panel.confirmQuit(), "cancel keeps the window open")

        assertEquals(1, asked)
    }

    @Test
    fun `confirming the quit falls through to the dirty tabs`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
        panel.scratchProvider = { source -> File(dir, "quitting.kts").apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        var askedRun = 0
        var askedTab = 0
        panel.quitRunningPrompt = { askedRun++; true }
        panel.confirmClosePrompt = { askedTab++; CloseChoice.DISCARD }

        assertTrue(panel.confirmQuit())

        assertEquals(1, askedRun, "the run is asked about first")
        assertEquals(1, askedTab, "and the unsaved document is still asked about")
    }

    @Test
    fun `quitting with nothing running does not ask about a run`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val idle = 1")
        var askedRun = 0
        panel.quitRunningPrompt = { askedRun++; true }
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        assertTrue(panel.confirmQuit())

        assertEquals(0, askedRun, "an idle window must not gain a new dialog")
    }

    @Test
    fun `a script waiting for input is described as waiting`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
        panel.scratchProvider = { source -> File(dir, "waiting.kts").apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        onEdt { panel.waitingForInput(true) }
        var waiting: Boolean? = null
        panel.quitRunningPrompt = { waiting = it; false }

        panel.confirmQuit()

        assertEquals(true, waiting, "the dialog has to say the script is waiting, not just running")
    }

    // ---- tabs, headers and undo -------------------------------------------

    @Test
    fun `each tab keeps its own undo history`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)

        panel.editorView().type("alpha")
        panel.newScript()
        panel.editorView().type("beta")

        assertEquals("beta", panel.scriptText())

        panel.selectTab(0)
        assertEquals("alpha", panel.scriptText())
        panel.editorView().undo()
        assertEquals("", panel.scriptText(), "undo in the first tab reverts the first tab's edit")

        panel.selectTab(1)
        assertEquals("beta", panel.scriptText(), "the second tab's history is its own")
    }

    @Test
    fun `every tab carries a close button next to its title`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)
        panel.newScript()

        val header = panel.tabHeader(1)
        assertTrue(header != null, "the second tab has no strip component")
        assertEquals("×", header!!.closeButton.text)
        assertEquals(panel.tabTitles()[1], header.titleLabel.text)
    }

    @Test
    fun `the close button closes the tab it sits on, not the one in front`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)
        panel.setScriptText("first")
        panel.newScript()
        panel.setScriptText("second")
        // Both tabs are unsaved at this point; closing one must not raise the real dialog.
        panel.confirmClosePrompt = { CloseChoice.DISCARD }
        onEdt { panel.selectTab(0) }

        onEdt { panel.tabHeader(1)!!.closeButton.doClick() }

        assertEquals(1, panel.tabCount())
        assertEquals("first", panel.scriptText(), "the tab in front must survive a neighbour's ×")
        assertEquals(0, panel.selectedTabIndex())
    }

    @Test
    fun `the close button still asks about unsaved edits`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)
        panel.newScript()
        onEdt { panel.selectTab(1) }
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.CANCEL }

        onEdt { panel.tabHeader(1)!!.closeButton.doClick() }

        assertEquals(2, panel.tabCount(), "cancel must leave the tab in place")
    }

    @Test
    fun `clicking a tab header brings that tab forward`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)
        panel.newScript()
        onEdt { panel.selectTab(1) }

        onEdt {
            val label = panel.tabHeader(0)!!.titleLabel
            label.dispatchEvent(
                java.awt.event.MouseEvent(label, java.awt.event.MouseEvent.MOUSE_PRESSED, 0L, 0, 1, 1, 1, false, 1)
            )
        }

        assertEquals(0, panel.selectedTabIndex())
    }

    @Test
    fun `a renamed tab updates the header without touching the text`() {
        val file = File(dir, "header.kts")
        file.writeText("val a = 1")
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)

        panel.setScriptText("val a = 2")

        assertEquals("* header.kts", panel.tabHeader(0)!!.titleLabel.text)
        assertEquals("* header.kts", panel.tabTitles()[0])
    }

    // ---- closing a tab ----------------------------------------------------

    @Test
    fun `closing a dirty tab asks first and cancel keeps everything`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.CANCEL }

        assertFalse(panel.closeCurrentTab())
        assertEquals(1, panel.tabCount())
        assertEquals("dirty", panel.scriptText())
    }

    @Test
    fun `discarding closes the tab and only the last close creates a fresh one`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        assertTrue(panel.closeCurrentTab())
        assertEquals(1, panel.tabCount(), "the window never ends up with zero documents")
        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `closing a tab releases its shared size and face listeners`() {
        val size = TextSize()
        val face = TextFace()
        val panel = KtsIdlePanel(session(), direct, textSize = size, textFace = face, documentIo = DocumentIo(direct))
        // The first file reuses the placeholder tab; the second one opens a new tab.
        val first = File(dir, "first.kts").apply { writeText("val a = 1") }
        val second = File(dir, "second.kts").apply { writeText("val b = 2") }
        panel.loadScript(first)
        panel.loadScript(second)
        val sizeBefore = size.listenerCount()
        val faceBefore = face.listenerCount()

        assertTrue(panel.closeTab(panel.currentTab()))

        assertEquals(sizeBefore - 1, size.listenerCount(), "the closed tab's editor stayed subscribed")
        assertEquals(faceBefore - 1, face.listenerCount(), "the closed tab's editor stayed subscribed")
    }

    @Test
    fun `a cancelled save dialog keeps the tab open and still dirty`() {
        // Ticket 09: "保存 → 在文件选择器里取消" must not close a tab that was never saved.
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.SAVE }
        panel.chooseSaveTarget = { null }

        assertFalse(panel.closeCurrentTab())
        assertEquals(1, panel.tabCount())
        assertTrue(panel.documentTitle().startsWith("* "), panel.documentTitle())
    }

    @Test
    fun `saving on close writes the file and clears the marker`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val kept = 1")
        val target = File(dir, "kept.kts")
        panel.confirmClosePrompt = { CloseChoice.SAVE }
        panel.chooseSaveTarget = { target }

        assertTrue(panel.closeCurrentTab())

        assertEquals("val kept = 1\n", File(dir, "kept.kts").readText())
        assertEquals(1, panel.tabCount(), "closing the only tab leaves an empty one behind")
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
    }

    // ---- opening files into tabs ------------------------------------------

    @Test
    fun `opening three files keeps all three tabs`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val files = (1..3).map { index ->
            File(dir, "doc$index.kts").apply { writeText("val v$index = $index") }
        }

        files.forEach { panel.loadScript(it) }

        val titles = panel.tabTitles()
        files.forEach { file ->
            assertTrue(file.name in titles, "$titles is missing ${file.name}")
        }
    }

    @Test
    fun `opening the same file twice selects the tab instead of duplicating it`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val file = File(dir, "once.kts").apply { writeText("val once = 1") }

        panel.loadScript(file)
        panel.newScript()
        val withBlank = panel.tabCount()
        panel.loadScript(file)

        assertEquals(withBlank, panel.tabCount(), "a second open must reuse the tab, not add one")
        assertEquals("once.kts — KTS IDLE", panel.documentTitle())
    }

    /**
     * Ticket 24: on a case-insensitive file system the chooser can hand back a different
     * spelling of a file that is already open. Two tabs would mean two buffers, and edits
     * in one would never reach the other.
     */
    @Test
    fun `opening the same file in another case reuses its tab`() {
        assumeTrue(isWindows, "the case-insensitive file system is the subject of this test")
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val file = File(dir, "Case.kts").apply { writeText("val cased = 1") }

        panel.loadScript(file)
        panel.loadScript(File(file.absolutePath.uppercase()))

        assertEquals(1, panel.tabCount())
    }

    @Test
    fun `closing the window asks about every dirty tab and stops on cancel`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val asked = mutableListOf<String>()
        withFile(panel)
        panel.setScriptText("first")
        panel.newScript()
        panel.setScriptText("second")
        panel.confirmClosePrompt = { tab ->
            asked += tab.editor.text()
            CloseChoice.CANCEL
        }

        assertFalse(panel.confirmCloseAll())
        assertEquals(2, panel.tabCount(), "a cancel must leave every tab in place")
        assertEquals(listOf("second"), asked, "the last tab is asked about first")

        panel.confirmClosePrompt = { CloseChoice.DISCARD }
        assertTrue(panel.confirmCloseAll())
    }

    @Test
    fun `a diagnostic from another tab switches to the tab that owns the file`() {
        val owner = File(dir, "owner.kts").apply { writeText("val owner = 1\n") }
        val other = File(dir, "other-tab.kts").apply { writeText("val other = 2\n") }
        val elsewhere = ScriptDiagnostic(
            message = "boom",
            line = 1,
            frames = listOf(ScriptFrame("Line_0_main", "boom", "owner.kts", 1, isUserCode = true))
        ).copy(path = owner.absolutePath)
        val panel = KtsIdlePanel(
            FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(elsewhere))),
            direct
        , documentIo = DocumentIo(direct))

        panel.loadScript(other)
        panel.loadScript(owner)
        panel.loadScript(other) // `other` stays selected while its run reports a fault in `owner`
        panel.runCurrentScript()
        drainEdt()

        onEdt { panel.consoleView().clickAt(panel.consoleText().indexOf("owner.kts:1")) }

        assertEquals("owner.kts — KTS IDLE", panel.documentTitle(), "the click must select the owner tab")
        assertEquals(1, panel.editorView().selectionLine())
    }

    @Test
    fun `tab titles truncate long names and mark unsaved edits`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val long = File(dir, "a-very-long-script-name-for-the-tab-bar.kts").apply { writeText("1") }

        panel.loadScript(long)
        val title = panel.tabTitles().first { it.contains("very-long") }

        assertTrue(title.length <= 20, "'$title' is longer than a tab should be")
        assertTrue(title.endsWith("…"), "'$title' should be truncated, not silently cut")

        panel.setScriptText("2")
        assertTrue(panel.tabTitles().any { it.startsWith("* ") }, panel.tabTitles().toString())
    }
}
