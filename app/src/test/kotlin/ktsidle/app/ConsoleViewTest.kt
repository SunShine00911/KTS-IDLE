package ktsidle.app

import ktsidle.app.ui.TextSize
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities

/** Tickets 03 and 04: the console's clickable input lines and clickable stack frames. */
class ConsoleViewTest {

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }

    /** ADR-0043: the console is text, so it zooms with the editor instead of sitting at 13 pt. */
    @Test
    fun `the console follows the shared size`() {
        val size = TextSize()
        val console = ConsoleView(size)
        assertEquals(TextSize.DEFAULT - 1, console.fontSize())

        size.adjust(4)

        assertEquals(TextSize.DEFAULT + 3, console.fontSize())
    }

    @Test
    fun `ctrl wheel zooms the console, a plain wheel only scrolls`() {        val console = ConsoleView()
        val start = console.fontSize()

        onEdt { console.dispatchWheel(rotation = -1, control = false) }
        assertEquals(start, console.fontSize(), "a plain wheel must scroll, not zoom")

        onEdt { console.dispatchWheel(rotation = -1, control = true) }
        assertEquals(start + 1, console.fontSize(), "Ctrl+wheel up must enlarge the output")
    }

    /** A zoom that only reached new output would leave the console half resized. */
    @Test
    fun `output already on screen is redrawn at the new size`() {
        val size = TextSize()
        val console = ConsoleView(size)
        onEdt { console.appendOutput("hello\n") }
        assertEquals(TextSize.DEFAULT - 1, console.firstRunSize())

        size.adjust(4)

        assertEquals(TextSize.DEFAULT + 3, console.firstRunSize())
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

    // ---- ticket 06: run blocks ---------------------------------------------

    private fun appendRun(console: ConsoleView, name: String, output: String) {
        console.appendNotice(RunBlocks.header(name))
        console.appendOutput(output)
        console.appendNotice(RunBlocks.done(java.time.Duration.ofMillis(10)))
    }

    @Test
    fun `trimming drops whole old runs and keeps the newest ones intact`() {
        val console = ConsoleView()
        onEdt {
            repeat(5) { appendRun(console, "demo.kts", "out$it\n") }
            console.trimRuns(2)
        }

        val text = console.text()
        assertFalse(text.contains("out3") && text.contains("out2"), "an old block survived: $text")
        assertTrue(text.startsWith(RunBlocks.HEADER_PREFIX), "the console must start on a block boundary: $text")
        assertTrue(text.contains("out4"), text)
        assertTrue(text.trim().endsWith("——"), "the newest block must keep its footer: $text")
        assertEquals(2, Regex("(?m)^" + Regex.escape(RunBlocks.HEADER_PREFIX)).findAll(text).count(), text)
    }

    @Test
    fun `trimming below the limit changes nothing`() {
        val console = ConsoleView()
        onEdt {
            appendRun(console, "demo.kts", "only\n")
            console.trimRuns(5)
        }

        assertTrue(console.text().contains("only"))
        assertTrue(console.text().startsWith(RunBlocks.HEADER_PREFIX))
    }

    /**
     * Ticket 13: a Check is a block too. If trimming did not recognise its header, checks
     * would pile up forever in a long session while runs were being dropped around them.
     */
    @Test
    fun `checks are blocks and are trimmed like runs`() {
        val console = ConsoleView()
        onEdt {
            repeat(3) { console.appendNotice(RunBlocks.header(RunBlocks.Action.Check, "demo.kts")) }
            console.trimRuns(1)
        }

        val text = console.text()
        assertTrue(text.startsWith(RunBlocks.CHECK_PREFIX), "the console must start on a check boundary: $text")
        assertEquals(1, RunBlocks.BLOCK_START.findAll(text).count(), text)
    }

    @Test
    fun `a check block and a run block are counted together when trimming`() {
        val console = ConsoleView()
        onEdt {
            appendRun(console, "demo.kts", "run1\n")
            console.appendNotice(RunBlocks.header(RunBlocks.Action.Check, "demo.kts"))
            console.appendNotice(RunBlocks.done(RunBlocks.Action.Check, java.time.Duration.ofMillis(10)))
            appendRun(console, "demo.kts", "run2\n")
            console.trimRuns(2)
        }

        val text = console.text()
        assertTrue(text.startsWith(RunBlocks.CHECK_PREFIX), "the check should be the oldest survivor: $text")
        assertTrue(text.contains("run2"), text)
        assertFalse(text.contains("run1"), "the oldest block should be gone: $text")
    }

    // ---- ADR-0042: a huge output must not become one EDT freeze -----------------

    /**
     * The document is written in pieces, so the whole text only exists after the event queue
     * drains. Pumping it here is the same thing a repaint would do between pieces.
     *
     * Every read goes through the event thread. Reading the document from the test thread
     * while a chunk is being inserted is a race the test used to lose under a loaded suite
     * (one observed failure: the snapshot came back with the output followed by the gap's
     * padding). Reading on the EDT serialises the snapshot with the insert it is waiting for.
     */
    @Test
    fun `a large output is appended in pieces without losing any of it`() {
        val console = ConsoleView()
        val output = (1..20_000).joinToString("") { "line $it\n" }

        onEdt { console.appendOutput(output) }
        var snapshot = ""
        onEdt { snapshot = console.text() }
        val deadline = System.currentTimeMillis() + 15_000
        while (snapshot.length < output.length && System.currentTimeMillis() < deadline) {
            onEdt { snapshot = console.text() }
            Thread.sleep(2)
        }

        assertEquals(output, snapshot)
    }

    @Test
    fun `clearing drops pieces that are still queued`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("x".repeat(200_000)) }
        onEdt { console.clear() }
        // Any queued piece would repaint the console the user just cleared.
        repeat(3) { onEdt { } }

        assertEquals("", console.text())
    }
}
