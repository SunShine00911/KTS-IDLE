package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import org.junit.jupiter.api.Assertions.assertEquals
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

    private class FakeSession(private val stdout: String = "") : KtsSession {
        val scripts = mutableListOf<String>()
        val expressions = mutableListOf<String>()
        var resets = 0

        override fun executeScript(source: String): ExecutionResult {
            scripts += source
            return ExecutionResult(stdout = stdout, stderr = "")
        }

        override fun evaluate(expression: String): ExecutionResult {
            expressions += expression
            return ExecutionResult(stdout = "", stderr = "", value = expression.length, valueType = "kotlin.Int")
        }

        override fun reset() {
            resets++
        }
    }

    private val direct = Executor { it.run() }

    private fun drainEdt() = SwingUtilities.invokeAndWait {}

    @Test
    fun `starts with an empty untitled script`() {
        val panel = KtsIdlePanel(FakeSession(), direct)

        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        assertEquals("", panel.consoleText())
    }

    @Test
    fun `opens an existing script and saves the edits back`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(FakeSession(), direct)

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
        val panel = KtsIdlePanel(FakeSession(), direct)
        panel.loadScript(file)

        panel.setScriptText("println(2)")
        assertEquals("* demo.kts — KTS IDLE", panel.documentTitle())

        panel.setScriptText("println(1)")
        assertEquals("demo.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `save as appends the kts extension`() {
        val panel = KtsIdlePanel(FakeSession(), direct)
        panel.setScriptText("val x = 1")

        val target = File(dir, "scratch")
        panel.saveScriptTo(target)

        assertEquals("val x = 1", File(dir, "scratch.kts").readText())
        assertEquals("scratch.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `running sends the editor text to the session and shows its output`() {
        val session = FakeSession(stdout = "ok\n")
        val panel = KtsIdlePanel(session, direct)
        panel.setScriptText("println(\"ok\")")

        panel.runCurrentScript()
        drainEdt()

        assertEquals(listOf("println(\"ok\")"), session.scripts)
        assertTrue(panel.consoleText().contains("ok"), "console showed '${panel.consoleText()}'")
    }

    @Test
    fun `repl submits to the same session the editor ran with`() {
        val session = FakeSession(stdout = "ok\n")
        val panel = KtsIdlePanel(session, direct)
        panel.setScriptText("val greeting = \"hi\"")
        panel.runCurrentScript()
        drainEdt()

        panel.submitRepl("greeting.length")
        drainEdt()

        assertEquals(listOf("val greeting = \"hi\""), session.scripts)
        assertEquals(listOf("greeting.length"), session.expressions)
        assertTrue(panel.consoleText().contains(">>> greeting.length"), panel.consoleText())
        assertTrue(panel.consoleText().contains("=> 15"), panel.consoleText())
    }

    @Test
    fun `reset clears the shared session but keeps the console history`() {
        val session = FakeSession(stdout = "ok\n")
        val panel = KtsIdlePanel(session, direct)
        panel.runCurrentScript()
        drainEdt()

        panel.resetSession()
        drainEdt()

        assertEquals(1, session.resets)
        assertTrue(panel.consoleText().contains("ok"))
        assertTrue(panel.consoleText().contains("会话已重置"))
    }

    @Test
    fun `new script clears the current file but keeps the console history`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val panel = KtsIdlePanel(FakeSession(stdout = "ok\n"), direct)
        panel.loadScript(file)
        panel.runCurrentScript()
        drainEdt()

        panel.newScript()

        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        assertTrue(panel.consoleText().contains("ok"))
    }
}
