package ktsidle.app

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Audit batch 8 (ADR-0069): the close flow and save/scratch status after a tab disappears
 * while its background write is still in flight. Split from [PanelAsyncIoTest] to keep both
 * suites below the class-size budget.
 */
class PanelAuditIoTest : PanelFixture() {

    private fun panel(io: ManualExecutor, fake: FakeSession = session()): KtsIdlePanel =
        KtsIdlePanel(fake, direct, documentIo = DocumentIo(io))

    private fun loadNow(panel: KtsIdlePanel, io: ManualExecutor, file: File) {
        onEdt { panel.loadScript(file) }
        onEdt { io.runAll() }
    }

    @Test
    fun `a tab closed while quit waits does not let another dirty tab slip out`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val c = File(dir, "c.kts").apply { writeText("c\n") }
        val b = File(dir, "b.kts").apply { writeText("b\n") }
        val a = File(dir, "a.kts").apply { writeText("a\n") }
        loadNow(panel, io, c)
        loadNow(panel, io, b)
        loadNow(panel, io, a)
        // Strip order is c, b, a; the close flow's snapshot starts at a (clean), then b, c.
        onEdt { panel.selectTab(1) }
        onEdt { panel.setScriptText("B changed") }
        onEdt { panel.selectTab(0) }
        onEdt { panel.setScriptText("C changed") }
        onEdt { panel.selectTab(2) }
        val cleanA = onEdt { panel.currentTab() }
        panel.confirmClosePrompt = { CloseChoice.SAVE }
        var ready = 0
        panel.onCloseReady = { ready++ }

        assertFalse(onEdt { panel.confirmQuit() })
        assertEquals(1, io.pending(), "the close flow starts with b's save")

        // Closing a tab in front of b in the reversed order used to shorten the live view
        // under the recursion, skipping c and closing the window without asking about it.
        onEdt { panel.closeTab(cleanA) }
        onEdt { io.runNext() }

        assertEquals(0, ready, "c is still dirty and must be asked about before the window closes")
        assertEquals(1, io.pending(), "c's save must be queued, not skipped")

        onEdt { io.runNext() }

        assertEquals(1, ready)
        assertEquals("C changed\n", c.readText())
        assertEquals("B changed\n", b.readText())
    }

    @Test
    fun `a save that lands after its tab closed restores the previous status`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val file = File(dir, "late-save.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("changed") }
        val before = statusLine(panel)
        onEdt { panel.saveScript() }
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        onEdt { panel.closeCurrentTab() }
        onEdt { io.runNext() }

        assertEquals(before, statusLine(panel), "a completed save must not leave 'saving' behind")
    }

    @Test
    fun `a save that fails after its tab closed is still visible in the status bar`() {
        val io = ManualExecutor()
        val panel = panel(io)
        val folder = File(dir, "gone-late").apply { mkdirs() }
        val file = File(folder, "late-fail.kts").apply { writeText("old\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("changed") }
        onEdt { panel.saveScript() }
        folder.deleteRecursively()
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        onEdt { panel.closeCurrentTab() }
        onEdt { io.runNext() }

        assertTrue("失败" in statusLine(panel), statusLine(panel))
        assertFalse("正在保存" in statusLine(panel), statusLine(panel))
    }

    @Test
    fun `a scratch write that fails after its tab closed is still visible`() {
        val io = ManualExecutor()
        val panel = panel(io)
        panel.scratchProvider = { throw IllegalStateException("scratch denied") }
        onEdt { panel.setScriptText("println(1)") }
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        onEdt { panel.runCurrentScript() }
        onEdt { panel.closeCurrentTab() }
        onEdt { io.runNext() }

        assertTrue("失败" in statusLine(panel), statusLine(panel))
        assertFalse("正在保存" in statusLine(panel), statusLine(panel))
    }
}
