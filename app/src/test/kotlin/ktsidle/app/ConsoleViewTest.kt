package ktsidle.app

import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities

/** Tickets 03 and 04: the console's clickable input lines and clickable stack frames. */
class ConsoleViewTest {

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    @Test
    fun `an echoed input line can be read back from any offset inside it`() {
        val console = ConsoleView()
        onEdt {
            console.appendOutput("hello\n")
            console.appendInput(">>> 1 + 1\n")
        }

        val text = console.text()
        assertEquals("1 + 1", console.inputLineAt(text.indexOf("1 + 1")))
        assertEquals("1 + 1", console.inputLineAt(text.indexOf(">>>")))
    }

    @Test
    fun `output lines and continuation lines are not clickable input`() {
        val console = ConsoleView()
        onEdt {
            console.appendOutput("hello\n")
            console.appendInput("... 42\n")
        }

        val text = console.text()
        assertNull(console.inputLineAt(text.indexOf("hello")))
        assertNull(console.inputLineAt(text.indexOf("42")))
    }

    @Test
    fun `clicking a line hands its text to the listener without running it`() {
        val console = ConsoleView()
        onEdt { console.appendInput(">>> val a = 1\n") }
        var loaded: String? = null
        console.onInputLineClicked = { loaded = it }

        onEdt { console.clickAt(console.text().indexOf("val a = 1")) }

        assertEquals("val a = 1", loaded)
    }

    // ---- ticket 04: frames and jumps ---------------------------------------

    private val boom = ScriptDiagnostic(
        message = "IllegalStateException: kaboom",
        frames = listOf(
            ScriptFrame("Line_0_main", "boom", "Line_0.main.kts", 1, isUserCode = true),
            ScriptFrame("org.apache.commons.lang3.StringUtils", "reverse", "StringUtils.java", 12, isUserCode = false)
        )
    )

    @Test
    fun `a diagnostic is drawn as a headline with indented frames`() {
        val console = ConsoleView()
        onEdt { console.appendDiagnostic(boom) }

        val text = console.text()
        assertTrue(text.startsWith("IllegalStateException: kaboom\n"), text)
        assertTrue(text.contains("  at Line_0_main.boom (Line_0.main.kts:1)\n"), text)
        assertTrue(text.contains("  [库] at org.apache.commons.lang3.StringUtils.reverse (StringUtils.java:12)\n"), text)
    }

    @Test
    fun `only the file line of a user frame is a jump target`() {
        val console = ConsoleView()
        onEdt { console.appendDiagnostic(boom) }
        val text = console.text()

        assertEquals(JumpTarget(null, 1, null), console.jumpTargetAt(text.indexOf("Line_0.main.kts:1")))
        assertNull(console.jumpTargetAt(text.indexOf("boom (")))
        assertNull(console.jumpTargetAt(text.indexOf("StringUtils.java:12")), "library frames are not navigable")
        assertNull(console.jumpTargetAt(text.indexOf("IllegalStateException")))
    }

    @Test
    fun `clicking a frame location asks for a jump and adds no output`() {
        val console = ConsoleView()
        onEdt { console.appendDiagnostic(boom) }
        var jumped: JumpTarget? = null
        console.onJumpRequested = { jumped = it }
        val before = console.text()

        onEdt { console.clickAt(before.indexOf("Line_0.main.kts:1")) }

        assertEquals(JumpTarget(null, 1, null), jumped)
        assertEquals(before, console.text(), "a click must not print anything")
    }

    @Test
    fun `clicking a frame name instead of its location does nothing`() {
        val console = ConsoleView()
        onEdt { console.appendDiagnostic(boom) }
        var jumped: JumpTarget? = null
        var loaded: String? = null
        console.onJumpRequested = { jumped = it }
        console.onInputLineClicked = { loaded = it }

        onEdt { console.clickAt(console.text().indexOf("boom (")) }

        assertNull(jumped)
        assertNull(loaded)
    }

    @Test
    fun `a diagnostic without frames still reads as one line`() {
        val console = ConsoleView()
        onEdt { console.appendDiagnostic(ScriptDiagnostic("会话历史不匹配")) }

        assertEquals("错误: 会话历史不匹配\n", console.text())
    }

    @Test
    fun `a compile error's position is clickable and keeps its column`() {
        val console = ConsoleView()
        onEdt { console.appendDiagnostic(ScriptDiagnostic("类型不匹配", line = 3, column = 5)) }
        var jumped: JumpTarget? = null
        console.onJumpRequested = { jumped = it }

        onEdt { console.clickAt(console.text().indexOf("列 5")) }

        assertEquals(JumpTarget(null, 3, 5), jumped)
    }
}
