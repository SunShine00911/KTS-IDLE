package ktsidle.app

import ktsidle.core.ExecutionResult
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The shell and the console: multi-line submissions, diagnostics painted onto the editor,
 * frames that jump back to a line, a script waiting for input, and folds (ADR-0046).
 */
class PanelConsoleTest : PanelFixture() {

    // ---- a multi-line submission stays one submission ---------------------

    @Test
    fun `an incomplete submission continues instead of failing`() {
        val fake = FakeSession(evaluation = { text ->
            if (text.trimEnd().endsWith("=")) ExecutionResult("", "", incomplete = true)
            else ExecutionResult("", "", value = "42", valueType = "kotlin.Int")
        })
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        val input = panel.replInputArea()

        input.setInput("fun f() =")
        input.pressEnter()
        drainEdt()

        assertEquals("...", input.promptText())
        assertEquals("fun f() =", input.inputText(), "the incomplete fragment must stay on the line")
        assertFalse(panel.consoleText().contains("错误"), panel.consoleText())

        input.setInput("fun f() =\n42")
        input.pressEnter()
        drainEdt()

        assertEquals(">>>", input.promptText())
        assertEquals("", input.inputText())
        assertEquals(listOf("fun f() =", "fun f() =\n42"), fake.expressions)
        assertTrue(panel.consoleText().contains("... 42"), panel.consoleText())
        assertTrue(panel.consoleText().contains("=> 42"), panel.consoleText())
    }

    @Test
    fun `a multi-line block is evaluated exactly once`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        val block = "val a = 1\nval b = 2\nprintln(a + b)"

        panel.replInputArea().setInput(block)
        panel.replInputArea().pressEnter()
        drainEdt()

        assertEquals(listOf(block), fake.expressions)
    }

    @Test
    fun `clicking an earlier shell line loads it without running it`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.submitRepl("1 + 1")
        drainEdt()
        val before = panel.consoleText()

        onEdt { panel.consoleView().clickAt(before.indexOf("1 + 1")) }
        drainEdt()

        assertEquals("1 + 1", panel.replInputArea().inputText())
        assertEquals(before, panel.consoleText(), "a click must not add output")
        assertEquals(listOf("1 + 1"), fake.expressions, "a click must not evaluate again")
    }

    // ---- diagnostics, frames and jumps ------------------------------------

    @Test
    fun `a failing run paints its diagnostics onto the editor`() {
        val panel = KtsIdlePanel(
            FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(failing()))),
            direct,
            documentIo = DocumentIo(direct)
        )
        panel.setScriptText("val a = 1\nboom()\n")
        withFile(panel)

        panel.runCurrentScript()
        drainEdt()

        assertTrue(panel.consoleText().contains("IllegalStateException: kaboom"), panel.consoleText())
        assertTrue(panel.editorView().errorRanges().isNotEmpty(), "the failing line should be marked")
    }

    @Test
    fun `clicking a console frame reveals that line in the editor`() {
        val panel = KtsIdlePanel(
            FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(failing()))),
            direct,
            documentIo = DocumentIo(direct)
        )
        panel.setScriptText("val a = 1\nboom()\n")
        withFile(panel)
        panel.runCurrentScript()
        drainEdt()
        val console = panel.consoleText()

        onEdt { panel.consoleView().clickAt(console.indexOf("Line_0.main.kts:2")) }

        assertEquals(2, panel.editorView().selectionLine())
        assertEquals("boom()", panel.editorView().selectedText())
        assertEquals(console, panel.consoleText(), "a jump must not print anything")
    }

    @Test
    fun `a frame from another document is ignored instead of jumping to the wrong line`() {
        val elsewhere = ScriptDiagnostic(
            message = "boom",
            frames = listOf(ScriptFrame("Line_2_main", "boom", "Line_2.main.kts", 7, isUserCode = true))
        ).copy(path = File(dir, "other.kts").absolutePath)
        val panel = KtsIdlePanel(
            FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(elsewhere))),
            direct,
            documentIo = DocumentIo(direct)
        )
        panel.setScriptText("val a = 1\n")
        withFile(panel)
        panel.runCurrentScript()
        drainEdt()

        onEdt { panel.consoleView().clickAt(panel.consoleText().indexOf("Line_2.main.kts:7")) }

        assertEquals(1, panel.editorView().selectionLine(), "the caret should stay where it was")
    }

    @Test
    fun `running a saved script tells the core which document it was`() {
        val file = File(dir, "demo.kts")
        file.writeText("println(1)")
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)

        panel.runCurrentScript()

        assertEquals(file.absolutePath, fake.lastPath)
    }

    @Test
    fun `jump from the console reaches a tab by bare file name`() {
        val file = File(dir, "demo.kts").apply {
            writeText((1..9).joinToString("\n") { "val v$it = $it" } + "\n")
        }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)
        onEdt { panel.consoleView().appendOutput("failed in demo.kts:5\n") }
        val console = panel.consoleView()

        onEdt { console.menu().refreshAt(onEdt { console.text() }.indexOf("demo.kts")) }
        onEdt { console.menu().click("转到 file:line") }

        assertEquals(5, panel.editorView().caretLine(), "the console text names the file, not its path")
    }

    @Test
    fun `a bare file name jump folds case on windows`() {
        assumeTrue(isWindows, "case-insensitive paths are a Windows rule")
        val file = File(dir, "demo.kts").apply {
            writeText((1..9).joinToString("\n") { "val v$it = $it" } + "\n")
        }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)
        onEdt { panel.consoleView().appendOutput("failed in DEMO.kts:5\n") }
        val console = panel.consoleView()

        onEdt { console.menu().refreshAt(onEdt { console.text() }.indexOf("DEMO.kts")) }
        onEdt { console.menu().click("转到 file:line") }

        assertEquals(5, panel.editorView().caretLine(), "the bare name differs only by case")
    }

    // ---- a script waiting for input ---------------------------------------

    /**
     * One Enter, one destination. While a script waits for input the line is the script's:
     * echoing it and *also* evaluating it as a shell fragment would answer a script and run
     * the same words as Kotlin, which is the one thing the user did not ask for.
     */
    @Test
    fun `an answer to a waiting script is not also evaluated as a shell fragment`() {
        val fake = session()
        val answers = CopyOnWriteArrayList<String>()
        val asked = CountDownLatch(1)
        fake.interact = { streams ->
            asked.countDown()
            answers += streams.input?.read(null)?.text ?: "eof"
        }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val panel = KtsIdlePanel(fake, worker, documentIo = DocumentIo(direct))
            withFile(panel)
            panel.runCurrentScript()

            assertTrue(asked.await(5, TimeUnit.SECONDS), "the run never asked for input")
            assertTrue(awaitAwaiting(panel), "the window never offered a place to answer")
            assertEquals("?", panel.replInputArea().promptText(), "the prompt still looks like the shell")

            panel.submitRepl("ada")

            assertTrue(awaitAnswer(answers, "ada"), "the answer never reached the script: $answers")
            assertTrue(
                fake.expressions.isEmpty(),
                "the answer was also evaluated as a shell fragment: ${fake.expressions}"
            )
            drainEdt()
            assertTrue(panel.consoleText().contains("? ada"), panel.consoleText())
        } finally {
            worker.shutdownNow()
        }
    }

    /** Esc is the way out of a script that will not stop asking: the stream ends. */
    @Test
    fun `escape ends a waiting script's input`() {
        val fake = session()
        val answers = CopyOnWriteArrayList<String>()
        val asked = CountDownLatch(1)
        fake.interact = { streams ->
            asked.countDown()
            answers += streams.input?.read(null)?.text ?: "eof"
        }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val panel = KtsIdlePanel(fake, worker, documentIo = DocumentIo(direct))
            withFile(panel)
            panel.runCurrentScript()

            assertTrue(asked.await(5, TimeUnit.SECONDS), "the run never asked for input")
            assertTrue(awaitAwaiting(panel), "the window never offered a place to answer")

            panel.replInputArea().pressEscape()

            assertTrue(awaitAnswer(answers, "eof"), "end of input never reached the script: $answers")
            drainEdt()
            assertTrue(panel.consoleText().contains("已结束脚本的输入"), panel.consoleText())
        } finally {
            worker.shutdownNow()
        }
    }

    @Test
    fun `the waiting state is announced where the user is already looking`() {
        val fake = session()
        val asked = CountDownLatch(1)
        fake.interact = { streams ->
            asked.countDown()
            streams.input?.read(null)
        }
        val worker = Executors.newSingleThreadExecutor()
        try {
            val panel = KtsIdlePanel(fake, worker, documentIo = DocumentIo(direct))
            withFile(panel)
            panel.runCurrentScript()

            assertTrue(asked.await(5, TimeUnit.SECONDS), "the run never started")
            assertTrue(awaitAwaiting(panel), "the window never offered a place to answer")
            val waiting = statusLine(panel)
            assertTrue("脚本正在等待输入" in waiting, waiting)

            // Esc is the way out, and the window has to stop asking for an answer: the prompt
            // goes back to the shell's, and the status line no longer says "waiting".
            panel.replInputArea().pressEscape()

            assertTrue(awaitAwaiting(panel, want = false), "the window stayed in the waiting state")
            val settled = statusLine(panel)
            assertFalse("脚本正在等待输入" in settled, settled)
            assertEquals(">>>", panel.replInputArea().promptText(), "the shell prompt did not come back")
        } finally {
            worker.shutdownNow()
        }
    }

    // ---- a long run folds -------------------------------------------------

    @Test
    fun `a run that prints 500 lines shows a folded view of it`() {
        val fake = session(stdout = (1..500).joinToString("") { "line$it\n" })
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        withFile(panel)

        onEdt { panel.runCurrentScript() }
        drainEdt()

        val shown = panel.consoleText()
        // Head + hint + 49 lines, plus the run header and the completion line.
        assertEquals(ConsoleBuffer.FOLD_AFTER + 3, shown.count { it == '\n' }, shown)
        assertTrue(shown.contains("line1\n"), "the first line is the one worth keeping above the fold")
        assertTrue(shown.contains("line500\n"), "the end of the output has to stay visible")
        assertFalse(shown.contains("line250\n"), "a middle line is on screen: not folded")
        assertTrue(shown.contains("已折叠 450 行"), shown.lines().firstOrNull { "已折叠" in it } ?: shown)
    }

    @Test
    fun `expanding the hint brings every line back`() {
        val fake = session(stdout = (1..500).joinToString("") { "line$it\n" })
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        withFile(panel)
        onEdt { panel.runCurrentScript() }
        drainEdt()

        val console = panel.consoleView()
        val hint = onEdt { console.text() }.indexOf("已折叠")
        assertTrue(hint > 0, "no hint to click")
        assertTrue(onEdt { console.toggleFoldAt(hint) }, "the hint did not take the click")

        val expanded = onEdt { console.text() }
        assertEquals(502, expanded.count { it == '\n' }, "500 lines plus the two separators")
        assertTrue(expanded.contains("line250\n"))
        assertEquals(onEdt { console.fullText() }, expanded, "an expanded view is the original text")
    }
}
