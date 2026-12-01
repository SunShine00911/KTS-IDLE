package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.Executor
import javax.swing.SwingUtilities

/**
 * Smoke test for the UI (ADR-0011): it only checks that the panel is wired to the
 * execution core through the public session interface. Behaviour tests live in the
 * highlighter, indentation, file, session-controller and REPL suites.
 */
class KtsIdlePanelTest {

    @TempDir
    lateinit var dir: File

    private fun session(stdout: String = "") = FakeSession(
        scriptResult = ExecutionResult(stdout = stdout, stderr = ""),
        evaluation = { ExecutionResult("", "", value = it, valueType = "kotlin.String") }
    )

    private val direct = Executor { it.run() }

    private fun drainEdt() = SwingUtilities.invokeAndWait {}

    @Test
    fun `starts with an empty untitled script`() {
        val panel = KtsIdlePanel(session(), direct)

        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        assertEquals("", panel.consoleText())
    }

    @Test
    fun `opens an existing script and saves the edits back`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(session(), direct)

        panel.loadScript(file)

        assertEquals("println(1)", panel.scriptText())
        assertEquals("demo.kts — KTS IDLE", panel.documentTitle())

        panel.setScriptText("println(2)")
        assertEquals("* demo.kts — KTS IDLE", panel.documentTitle())

        panel.saveScript()
        assertEquals("println(2)", file.readText())
        assertEquals("demo.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `unsaved marker clears when the text matches the file again`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(session(), direct)
        panel.loadScript(file)

        panel.setScriptText("println(2)")
        assertEquals("* demo.kts — KTS IDLE", panel.documentTitle())

        panel.setScriptText("println(1)")
        assertEquals("demo.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `save as appends the kts extension`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val x = 1")

        val target = File(dir, "scratch")
        panel.saveScriptTo(target)

        assertEquals("val x = 1", File(dir, "scratch.kts").readText())
        assertEquals("scratch.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `running sends the editor text to the session and shows its output`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct)
        panel.setScriptText("println(\"ok\")")

        panel.runCurrentScript()
        drainEdt()

        assertEquals(listOf("println(\"ok\")"), fake.scripts)
        assertTrue(panel.consoleText().contains("ok"), "console showed '${panel.consoleText()}'")
    }

    @Test
    fun `repl submits to the same session the editor ran with`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct)
        panel.setScriptText("val greeting = \"hi\"")
        panel.runCurrentScript()
        drainEdt()

        panel.submitRepl("greeting.length")
        drainEdt()

        assertEquals(listOf("val greeting = \"hi\""), fake.scripts)
        assertEquals(listOf("greeting.length"), fake.expressions)
        assertTrue(panel.consoleText().contains(">>> greeting.length"), panel.consoleText())
        assertTrue(panel.consoleText().contains("=> greeting.length"), panel.consoleText())
    }

    @Test
    fun `reset clears the shared session but keeps the console history`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct)
        panel.runCurrentScript()
        drainEdt()

        panel.resetSession()
        drainEdt()

        assertEquals(1, fake.resets)
        assertTrue(panel.consoleText().contains("ok"))
        assertTrue(panel.consoleText().contains("会话已重置"))
    }

    @Test
    fun `repl submissions are refused, not swallowed, while the core is busy`() {
        val queued = ArrayDeque<Runnable>()
        val fake = session()
        val panel = KtsIdlePanel(fake, Executor { queued.addLast(it) })
        panel.setScriptText("1")
        panel.runCurrentScript()

        assertFalse(panel.submitRepl("2"))
        assertTrue(fake.expressions.isEmpty())
        assertFalse(panel.consoleText().contains(">>> 2"))

        queued.removeFirst().run()
        drainEdt()

        assertTrue(panel.submitRepl("2"))
        queued.removeFirst().run()
        assertEquals(listOf("2"), fake.expressions)
    }

    @Test
    fun `send to repl submits the caret line`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)
        panel.setScriptText("val a = 1\nprintln(a)\n")

        panel.sendSelectionToRepl()
        drainEdt()

        assertEquals(listOf("val a = 1"), fake.expressions)
        assertTrue(panel.consoleText().contains(">>> val a = 1"))
    }

    @Test
    fun `new script clears the current file but keeps the console history`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(session(stdout = "ok\n"), direct)
        panel.loadScript(file)
        panel.runCurrentScript()
        drainEdt()

        panel.newScript()

        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        assertTrue(panel.consoleText().contains("ok"))
    }
}
