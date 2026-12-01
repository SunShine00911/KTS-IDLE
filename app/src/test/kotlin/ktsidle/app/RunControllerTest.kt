package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executor

class RunControllerTest {

    private class FakeSession(private val result: ExecutionResult) : KtsSession {
        val scripts = mutableListOf<String>()

        override fun executeScript(source: String): ExecutionResult {
            scripts += source
            return result
        }

        override fun evaluate(expression: String) = error("the run action must not evaluate")

        override fun reset() = error("the run action must not reset")
    }

    private class ThrowingSession : KtsSession {
        override fun executeScript(source: String): ExecutionResult = throw IllegalStateException("boom")

        override fun evaluate(expression: String) = error("unused")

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

        override fun clear() {
            entries.clear()
            entries += "clear" to ""
        }
    }

    private val direct = Executor { it.run() }

    private fun controller(session: KtsSession, console: RecordingConsole, onRunning: (Boolean) -> Unit = {}) =
        RunController(session, console, direct, onRunning)

    @Test
    fun `runs the current source through the session`() {
        val session = FakeSession(ExecutionResult(stdout = "hello\n", stderr = ""))
        val console = RecordingConsole()

        controller(session, console).run("println(\"hello\")")

        assertEquals(listOf("println(\"hello\")"), session.scripts)
        assertEquals("hello\n", console.text)
    }

    @Test
    fun `adds a newline to output that does not end with one`() {
        val session = FakeSession(ExecutionResult(stdout = "hello", stderr = ""))
        val console = RecordingConsole()

        controller(session, console).run("print(\"hello\")")

        assertEquals("hello\n", console.text)
    }

    @Test
    fun `does not double the newline`() {
        val session = FakeSession(ExecutionResult(stdout = "hello\n\n", stderr = ""))
        val console = RecordingConsole()

        controller(session, console).run("println(\"hello\")")

        assertEquals("hello\n\n", console.text)
    }

    @Test
    fun `stderr goes to the console as an error`() {
        val session = FakeSession(ExecutionResult(stdout = "", stderr = "warn\n"))
        val console = RecordingConsole()

        controller(session, console).run("System.err.println(\"warn\")")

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

        controller(session, console).run("foo")

        assertEquals("行 3, 列 5: 未解析的引用: foo\n", console.text)
        assertEquals("diagnostic", console.entries.single().first)
    }

    @Test
    fun `diagnostics without a location are still shown`() {
        val session = FakeSession(ExecutionResult("", "", errors = listOf(ScriptDiagnostic("依赖解析失败：找不到 'a:b:1'"))))
        val console = RecordingConsole()

        controller(session, console).run("x")

        assertEquals("错误: 依赖解析失败：找不到 'a:b:1'\n", console.text)
    }

    @Test
    fun `prints the value of the last expression`() {
        val session = FakeSession(ExecutionResult("", "", value = 42, valueType = "kotlin.Int"))
        val console = RecordingConsole()

        controller(session, console).run("6 * 7")

        assertTrue(console.text.contains("=> 42"), "expected the value, got '${console.text}'")
        assertTrue(console.text.contains("kotlin.Int"))
    }

    @Test
    fun `value without a reported type is printed bare`() {
        val session = FakeSession(ExecutionResult("", "", value = 42, valueType = null))
        val console = RecordingConsole()

        controller(session, console).run("6 * 7")

        assertEquals("=> 42\n", console.text)
    }

    @Test
    fun `reports an unexpected failure as a diagnostic`() {
        val console = RecordingConsole()

        controller(ThrowingSession(), console).run("x")

        assertTrue(console.text.contains("执行失败"))
        assertTrue(console.text.contains("boom"))
    }

    @Test
    fun `toggles the running state around the execution`() {
        val states = mutableListOf<Boolean>()
        val session = FakeSession(ExecutionResult("", ""))

        controller(session, RecordingConsole()) { states += it }.run("1")

        assertEquals(listOf(true, false), states)
    }

    @Test
    fun `clearing empties the console`() {
        val session = FakeSession(ExecutionResult("hello", ""))
        val console = RecordingConsole()
        val controller = controller(session, console)
        controller.run("println(\"hello\")")

        controller.clearOutput()

        assertEquals(listOf("clear" to ""), console.entries)
        assertFalse(console.text.contains("hello"))
    }
}
