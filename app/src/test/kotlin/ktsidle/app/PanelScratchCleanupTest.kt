package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * ADR-0063: scratch cleanup deferred while a run is busy is retried when the panel becomes
 * idle, and a path still pointed at by a live tab waits for its last holder.
 */
class PanelScratchCleanupTest : PanelFixture() {

    @Test
    fun `closing an untitled tab while its scratch run is busy deletes the file once the run ends`() {
        val queue = ManualExecutor()
        val panel = KtsIdlePanel(session(stdout = "ran\n"), queue, documentIo = DocumentIo(direct))
        val scratch = File(dir, "closing-scratch.kts")
        panel.scratchProvider = { source -> scratch.writeText(source); scratch }
        onEdt {
            panel.setScriptText("val busy = 1")
            panel.runCurrentScript()
        }
        assertTrue(panel.isBusy)
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        onEdt { panel.closeTab(panel.currentTab()) }
        assertTrue(scratch.exists(), "the in-flight run still reads the scratch")

        onEdt { queue.runNext() }

        assertFalse(scratch.exists(), "once the run ended nothing needs the scratch")
    }

    @Test
    fun `confirming quit while a run is busy registers the scratch and cleans it when the run ends`() {
        val queue = ManualExecutor()
        val panel = KtsIdlePanel(session(), queue, documentIo = DocumentIo(direct))
        val scratch = File(dir, "quit-busy-scratch.kts")
        panel.scratchProvider = { source -> scratch.writeText(source); scratch }
        onEdt {
            panel.setScriptText("val busy = 1")
            panel.runCurrentScript()
        }
        assertTrue(scratch.exists())
        var ready = 0
        panel.onCloseReady = { ready++ }
        panel.quitRunningPrompt = { true }
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        assertTrue(onEdt { panel.confirmQuit() })
        assertEquals(1, ready)
        assertTrue(scratch.exists(), "the run is still in flight, so the file must survive until it ends")

        onEdt { queue.runNext() }

        assertFalse(scratch.exists())
    }

    @Test
    fun `confirming quit while a scratch write is in flight starts no run and cleans up`() {
        val io = ManualExecutor()
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(io))
        val scratch = File(dir, "quit-pending-scratch.kts")
        panel.scratchProvider = { source -> scratch.writeText(source); scratch }
        onEdt {
            panel.setScriptText("val pending = 1")
            panel.runCurrentScript()
        }
        assertEquals(1, io.pending())
        var ready = 0
        panel.onCloseReady = { ready++ }
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        assertTrue(onEdt { panel.confirmQuit() })
        assertEquals(1, ready)

        onEdt { io.runNext() }
        assertEquals(1, io.pending(), "the completed write registers a cleanup job")
        onEdt { io.runNext() }

        assertFalse(scratch.exists())
        assertTrue(fake.scripts.isEmpty(), "a confirmed close must not start the run")
    }

    @Test
    fun `a pending scratch discard keeps the file while another live tab uses the same path`() {
        val queue = ManualExecutor()
        val panel = KtsIdlePanel(session(), queue, documentIo = DocumentIo(direct))
        val firstFile = File(dir, "first-shared.kts").apply { writeText("val a = 1\n") }
        val secondFile = File(dir, "second-shared.kts").apply { writeText("val b = 2\n") }
        onEdt {
            panel.loadScript(firstFile)
            panel.loadScript(secondFile)
        }
        val secondTab = onEdt { panel.currentTab() }
        onEdt { panel.selectTab(0) }
        val firstTab = onEdt { panel.currentTab() }
        val scratch = File(dir, "shared-pending.kts").apply { writeText("shared") }
        onEdt {
            firstTab.scratchPath = scratch
            secondTab.scratchPath = scratch
            panel.runCurrentScript()
        }
        assertTrue(panel.isBusy)

        onEdt { panel.closeTab(firstTab) }
        while (queue.pending() > 0) onEdt { queue.runNext() }

        assertTrue(scratch.exists(), "the second tab still points at the shared path")

        onEdt { panel.closeTab(secondTab) }

        assertFalse(scratch.exists(), "closing the last holder deletes the file")
    }

    @Test
    fun `a rejected cleanup job is logged instead of disappearing`() {
        val logHome = File(dir, "log-home").apply { mkdirs() }
        val log = AppLog.install(logHome, redirectStderr = false)
        try {
            assertTrue(log != null, "the log has to be creatable in a writable home")
            val io = ManualExecutor()
            io.rejectAll()
            val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(io))
            val scratch = File(dir, "rejected-cleanup.kts").apply { writeText("x") }

            onEdt {
                panel.currentTab().scratchPath = scratch
                panel.closeTab(panel.currentTab())
            }

            val text = log!!.readText()
            assertTrue("scratch cleanup failed" in text, text)
            assertTrue("RejectedExecutionException" in text, text)
        } finally {
            AppLog.close()
        }
    }
}
