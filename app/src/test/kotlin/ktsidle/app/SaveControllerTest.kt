package ktsidle.app

import java.io.File
import javax.swing.JTabbedPane
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The save continuation table on its own (ADR-0069): the panel tests cover the flows, this
 * pinpoints the isolation of one broken continuation from the others waiting on the same write.
 */
class SaveControllerTest : PanelFixture() {

    @Test
    fun `one failing save continuation does not drop the next one`() {
        val io = ManualExecutor()
        val file = File(dir, "continuation.kts").apply { writeText("old\n") }
        val tabs = TabSet(JTabbedPane())
        val tab = EditorTab()
        tabs.add(tab, {}, {})
        tab.editor.setText("first")
        tab.file = file
        tab.savedText = "old\n"
        var status = "ready"
        val errors = mutableListOf<String>()
        val prompts = object : SavePrompts {
            override fun chooseSaveTarget(current: File?): File? = null
            override fun chooseConsoleTarget(current: File?): File? = null
            override fun overwritePrompt(tab: EditorTab, deleted: Boolean): OverwriteChoice = OverwriteChoice.DISCARD
            override fun replacePrompt(target: File, verb: String, shared: Boolean): Boolean = false
            override fun externalChangePrompt(tab: EditorTab): ExternalChangeChoice = ExternalChangeChoice.KEEP
            override fun fileDeletedPrompt(tab: EditorTab): DeletedChoice = DeletedChoice.KEEP
            override fun confirmDiscardPrompt(tab: EditorTab): Boolean = false
            override fun reportError(message: String) { errors += message }
        }
        val save = SaveController(
            tabs = tabs,
            documentIo = DocumentIo(io),
            currentTab = { tab },
            status = { status = it },
            statusNow = { status },
            prompts = prompts
        )
        var second = 0

        onEdt {
            save.saveDocument(tab) { throw IllegalStateException("first continuation broke") }
            save.saveDocument(tab) { second++ }
        }
        onEdt { io.runAll() }
        drainEdt()

        assertEquals(1, second, "the later continuation must still run")
        assertTrue(errors.isEmpty(), errors.toString())
        assertEquals("first\n", file.readText())
        assertTrue("已保存" in status, status)
    }
}
