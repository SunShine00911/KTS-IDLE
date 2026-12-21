package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * ADR-0063: a run or check executes the snapshot that reached disk, even when the user keeps
 * typing while the asynchronous write is still in flight.
 */
class PanelRunSnapshotTest : PanelFixture() {

    private fun panel(io: ManualExecutor, fake: FakeSession = session()): KtsIdlePanel =
        KtsIdlePanel(fake, direct, documentIo = DocumentIo(io))

    private fun loadNow(panel: KtsIdlePanel, io: ManualExecutor, file: File) {
        onEdt { panel.loadScript(file) }
        onEdt { io.runAll() }
    }

    @Test
    fun `F5 runs the saved snapshot when typing continues while the save is in flight`() {
        val io = ManualExecutor()
        val fake = session(stdout = "ran\n")
        val panel = panel(io, fake)
        val file = File(dir, "snapshot-run.kts").apply { writeText("val old = 0\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val snapshot = 1\n") }

        onEdt { panel.runCurrentScript() }
        onEdt { panel.setScriptText("val typed = 2\n") }
        onEdt { io.runNext() }

        assertEquals("val snapshot = 1\n", file.readText())
        assertEquals(listOf("val snapshot = 1\n"), fake.scripts)
        assertEquals("val typed = 2\n", onEdt { panel.scriptText() })
        assertTrue(onEdt { panel.currentTab().isDirty }, "typing after the snapshot must stay dirty")
    }

    @Test
    fun `check checks the saved snapshot when typing continues while the save is in flight`() {
        val io = ManualExecutor()
        val fake = session()
        val panel = panel(io, fake)
        val file = File(dir, "snapshot-check.kts").apply { writeText("val old = 0\n") }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val snapshot = 1\n") }

        onEdt { panel.checkCurrentScript() }
        onEdt { panel.setScriptText("val typed = 2\n") }
        onEdt { io.runNext() }

        assertEquals("val snapshot = 1\n", file.readText())
        assertEquals(listOf("val snapshot = 1\n" to file.absolutePath), fake.checks)
        assertEquals("val typed = 2\n", onEdt { panel.scriptText() })
        assertTrue(onEdt { panel.currentTab().isDirty })
    }

    @Test
    fun `an untitled run executes the scratch snapshot when typing continues while the write is in flight`() {
        val io = ManualExecutor()
        val fake = session()
        val panel = panel(io, fake)
        val scratch = File(dir, "snapshot-scratch.kts")
        panel.scratchProvider = { source -> scratch.writeText(source); scratch }
        onEdt { panel.setScriptText("println(\"old\")") }

        onEdt { panel.runCurrentScript() }
        onEdt { panel.setScriptText("println(\"typed\")") }
        onEdt { io.runNext() }

        assertEquals("println(\"old\")", scratch.readText())
        assertEquals(listOf("println(\"old\")"), fake.scripts)
        assertEquals("println(\"typed\")", onEdt { panel.scriptText() })
        assertTrue(onEdt { panel.currentTab().isDirty })
    }

    @Test
    fun `a CRLF file executes its LF snapshot and stays CRLF on disk`() {
        val io = ManualExecutor()
        val fake = session()
        val panel = panel(io, fake)
        val file = File(dir, "crlf.kts").apply {
            writeBytes("val a = 1\r\nval b = 2\r\n".toByteArray(Charsets.UTF_8))
        }
        loadNow(panel, io, file)
        onEdt { panel.setScriptText("val c = 3\n") }

        onEdt { panel.runCurrentScript() }
        onEdt { panel.setScriptText("val typed = 4\n") }
        onEdt { io.runNext() }

        assertEquals("val c = 3\r\n", String(file.readBytes(), Charsets.UTF_8))
        assertEquals(listOf("val c = 3\n"), fake.scripts, "the compiler sees LF; CRLF is disk encoding")
        assertEquals("val typed = 4\n", onEdt { panel.scriptText() })
        assertTrue(onEdt { panel.currentTab().isDirty })
    }
}
