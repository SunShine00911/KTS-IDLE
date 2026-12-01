package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executor

/**
 * One controller owns both entry points so the editor and the REPL provably share a
 * session (ADR-0005) and never run concurrently (ADR-0018).
 */
class SessionControllerTest {

    private class FakeSession(private val result: ExecutionResult) : KtsSession {
        val scripts = mutableListOf<String>()
        val expressions = mutableListOf<String>()
        var resets = 0

        override fun executeScript(source: String): ExecutionResult {
            scripts += source
            return result
        }

        override fun evaluate(expression: String): ExecutionResult {
            expressions += expression
            return result
        }

        override fun reset() {
            resets++
        }
    }

    private class ThrowingSession : KtsSession {
        override fun executeScript(source: String): ExecutionResult = throw IllegalStateException("boom")
        override fun evaluate(expression: String): ExecutionResult = throw IllegalStateException("boom")
        override fun reset() = error("unused")
    }

    private class RecordingConsole : ConsoleSink {
        val entries = mutableListOf<Pair<String, String>>()

        val text: String get() = entries.joinToString("") { it.second }

        override fun appendOutput(text: String) {
            entries += "output" to text
        }

        override fun appendError(text: String) {
            entries += "error" to text
        }

        override fun appendDiagnostic(text: String) {
            entries += "diagnostic" to text
        }

        override fun appendInput(text: String) {
            entries += "input" to text
        }

        override fun appendNotice(text: String) {
            entries += "notice" to text
        }

        override fun clear() {
            entries.clear()
            entries += "clear" to ""
        }
    }

    private val direct = Executor { it.run() }

    private fun controller(session: KtsSession, console: RecordingConsole, onRunning: (Boolean) -> Unit = {}) =
        SessionController(session, console, direct, onRunning)

    @Test
    fun `runs the current source through the session`() {
        val session = FakeSession(ExecutionResult(stdout = "hello\n", stderr = ""))
        val console = RecordingConsole()

        controller(session, console).runScript("println(\"hello\")")

        assertEquals(listOf("println(\"hello\")"), session.scripts)
        assertEquals("hello\n", console.text)
    }

    @Test
    fun `evaluates expressions through the session, not the script entry point`() {
        val session = FakeSession(ExecutionResult(stdout = "", stderr = "", value = 2, valueType = "kotlin.Int"))
        val console = RecordingConsole()

        controller(session, console).evaluate("1 + 1")

        assertEquals(listOf("1 + 1"), session.expressions)
        assertTrue(session.scripts.isEmpty())
        assertEquals("=> 2  (kotlin.Int)\n", console.text)
    }

    @Test
    fun `adds a newline to output that does not end with one`() {
        val session = FakeSession(ExecutionResult(stdout = "hello", stderr = ""))

        val console = RecordingConsole()
        controller(session, console).runScript("print(\"hello\")")

        assertEquals("hello\n", console.text)
    }

    @Test
    fun `stderr goes to the console as an error`() {
        val session = FakeSession(ExecutionResult(stdout = "", stderr = "warn\n"))
        val console = RecordingConsole()

        controller(session, console).runScript("System.err.println(\"warn\")")

        assertEquals(listOf("error" to "warn\n"), console.entries)
    }

    @Test
    fun `diagnostics carry their location when the core supplies one`() {
        val session = FakeSession(
            ExecutionResult(
                stdout = "",
                stderr = "",
                errors = listOf(ScriptDiagnostic("未解析的引用: foo", line = 3, column = 5))
            )
        )
        val console = RecordingConsole()

        controller(session, console).runScript("foo")

        assertEquals("行 3, 列 5: 未解析的引用: foo\n", console.text)
        assertEquals("diagnostic", console.entries.single().first)
    }

    @Test
    fun `compiler severity prefixes are dropped`() {
        val session = FakeSession(
            ExecutionResult("", "", errors = listOf(ScriptDiagnostic("ERROR Unresolved reference: n", 1, 1)))
        )
        val console = RecordingConsole()

        controller(session, console).evaluate("n + 1")

        assertEquals("行 1, 列 1: Unresolved reference: n\n", console.text)
    }

    @Test
    fun `diagnostics without a location are still shown`() {
        val session = FakeSession(
            ExecutionResult("", "", errors = listOf(ScriptDiagnostic("依赖解析失败：找不到 'a:b:1'")))
        )
        val console = RecordingConsole()

        controller(session, console).evaluate("x")

        assertEquals("错误: 依赖解析失败：找不到 'a:b:1'\n", console.text)
    }

    @Test
    fun `value without a reported type is printed bare`() {
        val session = FakeSession(ExecutionResult("", "", value = 42, valueType = null))
        val console = RecordingConsole()

        controller(session, console).evaluate("6 * 7")

        assertEquals("=> 42\n", console.text)
    }

    @Test
    fun `reports an unexpected failure as a diagnostic`() {
        val console = RecordingConsole()

        controller(ThrowingSession(), console).evaluate("x")

        assertTrue(console.text.contains("执行失败"))
        assertTrue(console.text.contains("boom"))
    }

    @Test
    fun `toggles the running state around both entry points`() {
        val states = mutableListOf<Boolean>()
        val session = FakeSession(ExecutionResult("", ""))

        val controller = controller(session, RecordingConsole()) { states += it }
        controller.runScript("1")
        controller.evaluate("1")

        assertEquals(listOf(true, false, true, false), states)
    }

    @Test
    fun `reset clears the session and leaves the console history in place`() {
        val session = FakeSession(ExecutionResult(stdout = "hello\n", stderr = ""))
        val console = RecordingConsole()
        val controller = controller(session, console)
        controller.runScript("println(\"hello\")")

        controller.reset()

        assertEquals(1, session.resets)
        assertTrue(console.text.contains("hello"), "history should survive a reset")
        assertEquals("notice", console.entries.last().first)
        assertTrue(console.entries.last().second.contains("会话已重置"))
    }

    @Test
    fun `clearing empties the console`() {
        val session = FakeSession(ExecutionResult("hello", ""))
        val console = RecordingConsole()
        val controller = controller(session, console)
        controller.runScript("println(\"hello\")")

        controller.clearOutput()

        assertEquals(listOf("clear" to ""), console.entries)
        assertFalse(console.text.contains("hello"))
    }
}
