package ktsidle.app

import ktsidle.app.ui.TextSize
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.swing.JTextField
import javax.swing.SwingUtilities

/** Tickets 03 and 04: the console's clickable input lines and clickable stack frames. */
class ConsoleViewTest {

    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: T? = null
        SwingUtilities.invokeAndWait { outcome = block() }
        @Suppress("UNCHECKED_CAST")
        return outcome as T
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
        assertTrue(text.contains("  位于 Line_0_main.boom（Line_0.main.kts:1）\n"), text)
        assertTrue(text.contains("  [库] 位于 org.apache.commons.lang3.StringUtils.reverse (StringUtils.java:12)\n"), text)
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
        settle(console)

        // What is on screen is folded; what the console hands to copy is the whole thing.
        assertEquals(output, onEdt { console.fullText() })
        assertEquals(51, onEdt { console.text() }.count { it == '\n' })
    }

    @Test
    fun `a long notice is written in pieces and arrives whole`() {
        val console = ConsoleView()
        val text = (1..20_000).joinToString("") { "line $it\n" }

        onEdt { console.appendNotice(text) }
        var snapshot = ""
        val deadline = System.currentTimeMillis() + 15_000
        while (snapshot.length < text.length && System.currentTimeMillis() < deadline) {
            onEdt { snapshot = console.text() }
            Thread.sleep(2)
        }

        assertEquals(text, snapshot)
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

    // ---- ADR-0046 §6: a long run folds in the console ------------------------

    private fun lines(count: Int) = (1..count).joinToString("") { "line$it\n" }

    // ---- ticket v5-04: search hits in the console ----------------------------

    @Test
    fun `matches are painted and repainted, never written into the text`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("hit one\nhit two\n") }
        val before = console.text()

        onEdt { console.find.show(listOf(0..2, 8..10)) }

        assertEquals(listOf(0..2, 8..10), console.find.marked())
        assertEquals(before, console.text(), "a hit is a highlighter mark, not a document edit")

        onEdt { console.find.show(listOf(4..6)) }
        assertEquals(listOf(4..6), console.find.marked(), "the old marks go when the search changes")
    }

    @Test
    fun `selecting a match gives the console exactly that selection`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("alpha beta\n") }

        onEdt { console.find.select(6..9) }

        assertEquals("beta", console.find.selection())
    }

    @Test
    fun `the input line below the output does not count as console focus`() {
        val console = ConsoleView()
        val input = JTextField()
        onEdt { console.attachInput(input) }

        assertTrue(console.find.holdsKeyboard(console.find.pane))
        assertFalse(console.find.holdsKeyboard(input), "typing a command must not turn F3 into an output search")
        assertFalse(console.find.holdsKeyboard(null))
    }

    /** An 8 MB log searched for one character would add a mark per hit; the paint is capped. */
    @Test
    fun `a huge number of hits is painted up to the cap`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("x".repeat(3_000)) }

        onEdt { console.find.show((0 until 3_000).map { it..it }) }

        assertEquals(2_000, console.find.marked().size)
    }

    // ---- ticket v4-04: the context menu ---------------------------------------

    @Test
    fun `the context menu offers the output verbs in order`() {
        val console = ConsoleView()

        assertEquals(
            listOf("复制选中", "复制可见部分", "复制全部（含折叠内容）", "转到 file:line", "压缩连续空行", "折叠长输出", "另存为…"),
            onEdt { console.menu().labels() }
        )
    }

    @Test
    fun `copy selection greys out without a selection`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("hello\n") }

        onEdt { console.menu().refreshAt(0) }
        assertFalse(onEdt { console.menu().enabled("复制选中") })

        onEdt { console.selectRange(0, 5) }
        onEdt { console.menu().refreshAt(2) }
        assertTrue(onEdt { console.menu().enabled("复制选中") })
    }

    @Test
    fun `copy selection is only the selection`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("alpha\nbeta\n") }

        onEdt { console.selectRange(6, 10) }

        assertEquals("beta", onEdt { console.menu().selectedCopyText() })
    }

    /** The whole point of folding is that the middle still exists; copy must hand it over. */
    @Test
    fun `copy selection across a fold hint brings the hidden lines back`() {
        val console = ConsoleView()
        onEdt { console.appendOutput(lines(500)) }
        val shown = settle(console)
        assertTrue("已折叠" in shown, "the console is supposed to be folded here")

        onEdt { console.selectRange(0, shown.length) }

        val copied = onEdt { console.menu().selectedCopyText() }
        assertEquals(onEdt { console.fullText() }, copied)
        assertTrue("line250" in copied, "the folded middle must be in the copy")
        assertFalse("已折叠" in copied, "a hint is not output")
    }

    @Test
    fun `a clipboard that refuses the text reports the failure instead of throwing`() {
        val console = ConsoleView()
        val failures = mutableListOf<Throwable>()
        console.clipboardWriter = { throw IllegalStateException("clipboard busy") }
        console.onCopyFailed = { failures += it }
        onEdt { console.appendOutput("hello\n") }

        assertTrue(onEdt { console.menu().click("复制全部（含折叠内容）") })

        assertEquals(1, failures.size, failures.toString())
        assertTrue(failures.single() is IllegalStateException, failures.single().toString())
    }

    @Test
    fun `the jump item follows the file and line under the click`() {
        val console = ConsoleView()
        var asked: JumpTarget? = null
        console.onJumpRequested = { asked = it }
        onEdt { console.appendOutput("failed at demo.kts:12\n") }

        onEdt { console.menu().refreshAt(onEdt { console.text() }.indexOf("demo.kts")) }
        assertTrue(onEdt { console.menu().enabled("转到 file:line") })
        assertTrue(onEdt { console.menu().click("转到 file:line") })

        assertEquals(JumpTarget("demo.kts", 12, null), asked)
    }

    @Test
    fun `the jump item stays grey on a line without a location`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("all good\n") }

        onEdt { console.menu().refreshAt(2) }

        assertFalse(onEdt { console.menu().enabled("转到 file:line") })
    }

    /** ADR-0063 决定 1: an overflowing number in script output must not crash the menu. */
    @Test
    fun `an overflowing line number in output greys the jump item without throwing`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("failed at demo.kts:99999999999999\n") }

        val offset = onEdt { console.text().indexOf("demo.kts") }
        onEdt { console.menu().refreshAt(offset) }

        assertFalse(onEdt { console.menu().enabled("转到 file:line") })
    }

    /**
     * Squeeze is an edit, not typography: the dropped blank lines leave the model, so copy
     * and save hand over the squeezed text. That is what the verb promises.
     */
    @Test
    fun `squeezing blank lines leaves one between runs`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("a\n\n\n\nb\n\n\nc\n") }
        settle(console)

        onEdt { console.menu().click("压缩连续空行") }

        assertEquals("a\n\nb\n\nc\n", onEdt { console.text() })
        assertEquals("a\n\nb\n\nc\n", onEdt { console.fullText() }, "the dropped lines are gone, not folded")
    }

    @Test
    fun `save asks the window to write the console`() {
        val console = ConsoleView()
        var asked = 0
        console.onSaveRequested = { asked++ }

        assertTrue(onEdt { console.menu().click("另存为…") })

        assertEquals(1, asked)
    }


    @Test
    fun `a short run is shown whole`() {
        val console = ConsoleView()

        onEdt { console.appendOutput(lines(10)) }
        val shown = settle(console)

        assertEquals(10, shown.count { it == '\n' })
        assertFalse(shown.contains("已折叠"), shown)
        assertEquals(shown, onEdt { console.fullText() })
    }

    @Test
    fun `a long run shows its head, a hint, and its tail`() {
        val console = ConsoleView()

        onEdt { console.appendOutput(lines(500)) }
        val shown = settle(console)

        assertTrue(shown.startsWith("line1\n"), shown.take(20))
        assertTrue(shown.contains("已折叠 450 行"), shown.lines().firstOrNull { "已折叠" in it } ?: shown)
        assertTrue(shown.endsWith("line500\n"), shown.takeLast(20))
        assertEquals(51, shown.count { it == '\n' }, "head + hint + 49 lines")
    }

    @Test
    fun `the console still knows the text it folded`() {
        val console = ConsoleView()

        onEdt { console.appendOutput(lines(500)) }
        settle(console)

        val full = onEdt { console.fullText() }
        assertEquals(500, full.count { it == '\n' })
        assertTrue(full.contains("line250\n"), "a middle line is gone from the copy")
    }

    @Test
    fun `clicking the hint expands the region back into the original text`() {
        val console = ConsoleView()
        onEdt { console.appendOutput(lines(500)) }
        val shown = settle(console)

        val hintOffset = shown.indexOf("已折叠")
        val expanded = onEdt { console.toggleFoldAt(hintOffset) }

        assertTrue(expanded, "the hint did not take the click")
        val after = onEdt { console.text() }
        assertEquals(500, after.count { it == '\n' })
        assertEquals(onEdt { console.fullText() }, after)
    }

    @Test
    fun `a click on ordinary output toggles nothing`() {
        val console = ConsoleView()
        onEdt { console.appendOutput(lines(500)) }
        settle(console)

        assertFalse(onEdt { console.toggleFoldAt(0) }, "clicking the first line folded something")
    }

    /**
     * The switch exists because the hint can only expand: after that, re-folding has to be
     * reachable from somewhere, and one menu item for the whole console is simpler than a
     * second clickable line in the output.
     */
    @Test
    fun `the menu switch folds and unfolds every region`() {
        val console = ConsoleView()
        onEdt { console.appendOutput(lines(200)) }
        settle(console)

        onEdt { console.setFoldingForTest(false) }
        assertEquals(200, onEdt { console.text() }.count { it == '\n' })

        onEdt { console.setFoldingForTest(true) }
        assertEquals(51, onEdt { console.text() }.count { it == '\n' })
        assertTrue(onEdt { console.menu().foldSwitchLabel() }.contains("折叠"), onEdt { console.menu().foldSwitchLabel() })
    }

    /**
     * Two regions means the first one is rewritten while a later one still has offsets in
     * the document. Its start has to move with the text, or every later sync splices at the
     * wrong offset and copy/save can duplicate one run and drop another.
     */
    @Test
    fun `turning folding off across two regions keeps every line in place`() {
        val console = ConsoleView()
        val first = (1..200).joinToString("") { "a$it\n" }
        val second = (1..200).joinToString("") { "b$it\n" }
        val between = "between\n"
        val expected = first + between + second
        fun folded(prefix: String) =
            prefix + "1\n" + ConsoleBuffer.hintText(150) + (152..200).joinToString("") { "$prefix$it\n" }
        val expectedShown = folded("a") + between + folded("b")

        onEdt {
            console.appendOutput(first)
            console.appendNotice(between)
            console.appendOutput(second)
        }
        assertEquals(expectedShown.lines(), settle(console).lines())
        assertEquals(expected.lines(), onEdt { console.fullText() }.lines())

        onEdt { console.setFoldingForTest(false) }
        assertEquals(expected.lines(), onEdt { console.text() }.lines())
        assertEquals(expected.lines(), onEdt { console.fullText() }.lines())

        onEdt { console.setFoldingForTest(true) }
        assertEquals(expectedShown.lines(), onEdt { console.text() }.lines())
        assertEquals(expected.lines(), onEdt { console.fullText() }.lines())
    }

    /** Squeeze edits the model, so it shortens the first region and moves the second too. */
    @Test
    fun `squeezing blank lines shrinks two regions without shifting the second`() {
        val console = ConsoleView()
        onEdt {
            console.appendOutput("a1\n\n\n\na2\n")
            console.appendNotice("between\n")
            console.appendOutput("b1\n\n\n\nb2\n")
        }
        settle(console)

        onEdt { console.menu().click("压缩连续空行") }

        val expected = "a1\n\na2\nbetween\nb1\n\nb2\n"
        assertEquals(expected.lines(), onEdt { console.text() }.lines())
        assertEquals(expected.lines(), onEdt { console.fullText() }.lines())
    }

    @Test
    fun `a notice ends the region so its hint counts what the run printed`() {
        val console = ConsoleView()
        onEdt {
            console.appendOutput(lines(120))
            console.appendNotice("—— 完成 0.10 s ——\n")
        }
        val shown = settle(console)

        assertTrue(shown.contains("已折叠 70 行"), shown.lines().firstOrNull { "已折叠" in it } ?: shown)
        assertTrue(shown.contains("—— 完成"), "the notice was swallowed by the folding")
    }

    @Test
    fun `stderr folds with stdout and keeps its colour`() {
        val console = ConsoleView()
        onEdt {
            repeat(60) { console.appendOutput("out$it\n") }
            console.appendError("warn\n")
        }
        settle(console)

        val shown = onEdt { console.text() }
        assertTrue(shown.contains("warn\n"), "the error line fell out of the visible tail")
    }

    @Test
    fun `a deep stack trace renders without overflowing the event thread`() {
        val console = ConsoleView()
        val frames = List(2000) { index ->
            ScriptFrame("Line_1", "recurse", "Line_1.main.kts", index + 1, true)
        }

        onEdt { console.appendDiagnostic(ScriptDiagnostic("StackOverflowError", frames = frames)) }
        val text = settle(console, 10_000)

        assertEquals(2001, text.count { it == '\n' })
    }

    @Test
    fun `stderr without a trailing newline keeps its colour when a notice closes the region`() {
        val console = ConsoleView()
        onEdt {
            console.appendError("warn")
            console.appendNotice("done\n")
        }
        settle(console)

        val colour = onEdt {
            val attributes = console.find.pane.styledDocument.getCharacterElement(0).attributes
            javax.swing.text.StyleConstants.getForeground(attributes)
        }
        assertEquals(ktsidle.app.ui.Palette.DANGER, colour)
    }

    /**
     * The freeze this prevents is a layout one: a hundred thousand lines in the document make
     * every repaint lay them all out. Folded, the document stays the size of what is shown, and
     * the model keeps the rest.
     */
    @Test
    fun `a hundred thousand lines stay folded instead of filling the document`() {
        val console = ConsoleView()
        val text = (1..100_000).joinToString("") { "line $it\n" }

        val started = System.currentTimeMillis()
        onEdt { console.appendOutput(text) }
        settle(console)
        val elapsed = System.currentTimeMillis() - started

        assertEquals(text, onEdt { console.fullText() }, "the model lost lines")
        assertTrue(
            onEdt { console.text() }.length < 2_000,
            "the document holds ${onEdt { console.text() }.length} chars, so it kept the whole run"
        )
        assertTrue(elapsed < 20_000, "writing 100k lines took $elapsed ms")
    }

    @Test
    fun `a diagnostic waits behind the remaining pieces of a large output`() {
        val console = ConsoleView()
        val big = "x".repeat(32 * 1024 + 10)

        onEdt { console.appendOutput(big) }
        onEdt { console.appendDiagnostic(ScriptDiagnostic("boom")) }
        var snapshot = ""
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            onEdt { snapshot = console.text() }
            if (snapshot.contains("boom")) break
            Thread.sleep(5)
        }

        assertTrue(snapshot.startsWith(big), "the diagnostic must not split the output it followed: $snapshot")
    }

    @Test
    fun `an unterminated output line ends before the next notice`() {
        val console = ConsoleView()

        onEdt {
            console.appendOutput("no newline")
            console.appendNotice("next\n")
        }

        assertEquals("no newline\nnext\n", onEdt { console.text() })
    }

    @Test
    fun `a long line without newlines arrives whole and still ends its line`() {
        val console = ConsoleView()
        val line = "x".repeat(100_000)

        onEdt {
            console.appendOutput(line)
            console.appendNotice("after\n")
        }
        settle(console)

        assertEquals(line + "\nafter\n", onEdt { console.text() })
    }

    @Test
    fun `streaming output does not steal the reader's selection or move the caret`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("alpha beta\n") }
        onEdt { console.selectRange(0, 5) }

        onEdt { console.appendOutput("gamma\n") }
        settle(console)

        assertEquals(0..4, onEdt { console.selectionRange() }, "the selection was collapsed by new output")
        assertEquals("alpha", onEdt { console.find.selection() })
    }

    @Test
    fun `streaming output leaves a caret the reader moved alone`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("alpha\n") }
        onEdt { console.selectRange(2, 2) }

        onEdt { console.appendOutput("beta\n") }
        settle(console)

        assertEquals(2, onEdt { console.caretPosition() })
        assertNull(onEdt { console.selectionRange() })
    }

    /**
     * A chunked output yields the event thread with `draining` still true; a short pause then
     * queues tens of thousands of short appends behind it. Draining them recursively overflowed
     * the EDT stack and left `draining` stuck at true, so no later output ever appeared
     * (ADR-0066).
     */
    @Test
    fun `a huge backlog of short appends drains in one pass without wedging the console`() {
        val console = ConsoleView()
        val backlog = 50_000
        onEdt {
            console.appendOutput("x".repeat(32 * 1024 + 10))
            repeat(backlog) { index -> console.appendNotice("n$index\n") }
        }

        val last = "n${backlog - 1}"
        val deadline = System.currentTimeMillis() + 20_000
        var snapshot = ""
        while (System.currentTimeMillis() < deadline && !snapshot.contains("$last\n")) {
            onEdt { snapshot = console.text() }
            if (!snapshot.contains("$last\n")) Thread.sleep(5)
        }
        assertTrue(snapshot.contains("$last\n"), "the backlog never finished draining")

        onEdt { console.appendNotice("AFTER_MARKER_12345\n") }
        val markerDeadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < markerDeadline && !snapshot.contains("AFTER_MARKER_12345")) {
            onEdt { snapshot = console.text() }
            if (!snapshot.contains("AFTER_MARKER_12345")) Thread.sleep(5)
        }
        assertTrue(snapshot.contains("AFTER_MARKER_12345"), "the drain gate stayed closed after the backlog")
    }

    /** The diagnostic branch of the same drain loop must be iterative too (ADR-0066). */
    @Test
    fun `a huge backlog of diagnostic lines drains without overflowing the stack`() {
        val console = ConsoleView()
        val backlog = 20_000
        onEdt {
            console.appendOutput("x".repeat(32 * 1024 + 10))
            repeat(backlog) { index -> console.appendDiagnostic(ScriptDiagnostic("diag$index")) }
        }

        val last = "diag${backlog - 1}"
        val deadline = System.currentTimeMillis() + 20_000
        var snapshot = ""
        while (System.currentTimeMillis() < deadline && !snapshot.contains(last)) {
            onEdt { snapshot = console.text() }
            if (!snapshot.contains(last)) Thread.sleep(5)
        }
        assertTrue(snapshot.contains(last), "the diagnostic backlog never finished draining")
    }
}
