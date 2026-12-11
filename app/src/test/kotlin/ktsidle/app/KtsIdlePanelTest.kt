package ktsidle.app

import ktsidle.app.ui.TextSize
import ktsidle.core.ExecutionResult
import ktsidle.core.KtsSession
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import ktsidle.core.SessionEvent
import ktsidle.core.SessionState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.HeadlessException
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.print.PrinterException
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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

    private val isWindows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    /**
     * ADR-0024 refuses to run a document that has no file — pressing Run on an untitled
     * document raises Save As, which blocks the event thread. Tests give the editor a file
     * first, holding whatever text they have already typed.
     */
    private fun withFile(panel: KtsIdlePanel, name: String = "run.kts") {
        val file = File(dir, name)
        file.writeText(panel.scriptText())
        onEdt { panel.loadScript(file) }
    }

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
        assertEquals("println(2)\n", file.readText())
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

        assertEquals("val x = 1\n", File(dir, "scratch.kts").readText())
        assertEquals("scratch.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `an untitled document runs through the scratch file instead of asking for a name`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct)
        val scratch = File(dir, "temp.kts")
        panel.scratchProvider = { source ->
            scratch.writeText(source)
            scratch
        }
        var askedForName = false
        panel.chooseSaveTarget = {
            askedForName = true
            null
        }
        panel.setScriptText("println(\"quick\")")

        panel.runCurrentScript()
        drainEdt()

        assertFalse(askedForName, "F5 on an empty document must not open Save As")
        assertEquals("println(\"quick\")", scratch.readText(), "__FILE__ has to point at real contents")
        assertEquals(listOf("println(\"quick\")"), fake.scripts)
        assertTrue(panel.documentTitle().startsWith("* 未命名"), panel.documentTitle())
        assertTrue(panel.sessionText().contains("temp.kts"), panel.sessionText())
    }

    @Test
    fun `when the scratch file cannot be written the save prompt comes back`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)
        val notices = mutableListOf<String>()
        panel.reportNotice = { notices += it }
        panel.scratchProvider = { throw java.io.IOException("目录只读") }
        panel.chooseSaveTarget = { null }
        panel.setScriptText("println(1)")

        panel.runCurrentScript()

        assertEquals("请先保存后再运行", panel.statusText())
        assertTrue(fake.scripts.isEmpty(), "nothing may run from a path that was never written")
        assertTrue(notices.single().contains("临时文件"), notices.single())
    }

    @Test
    fun `the session label names the file the session belongs to`() {
        val file = File(dir, "owner.kts").apply { writeText("val a = 1") }
        val panel = KtsIdlePanel(session(), direct)
        panel.loadScript(file)

        panel.runCurrentScript()
        drainEdt()

        assertTrue(panel.sessionText().contains("owner.kts"), panel.sessionText())
        assertTrue(panel.tabHeader(0)!!.sessionMark.isVisible, "the owning tab carries the mark")
    }

    @Test
    fun `switching tabs does not relabel the session`() {
        val first = File(dir, "first.kts").apply { writeText("val a = 1") }
        val second = File(dir, "second.kts").apply { writeText("val b = 2") }
        val panel = KtsIdlePanel(session(), direct)
        panel.loadScript(first)
        panel.runCurrentScript()
        drainEdt()

        onEdt { panel.loadScript(second) }

        assertTrue(panel.sessionText().contains("first.kts"), panel.sessionText())
        assertTrue(!panel.tabHeader(1)!!.sessionMark.isVisible, "a tab that never ran is not the session's")
    }

    @Test
    fun `the session label carries the arguments of the last run`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.loadScript(File(dir, "args.kts").apply { writeText("val a = 1") })
        panel.promptArguments { "--input a.txt" }

        panel.runWithArguments()
        drainEdt()

        assertTrue(panel.sessionText().contains("args=[\"--input\", \"a.txt\"]"), panel.sessionText())
        assertTrue(panel.consoleText().contains("args=[\"--input\", \"a.txt\"]"), panel.consoleText())
    }

    @Test
    fun `resetting the session clears the owner and the mark`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.loadScript(File(dir, "gone.kts").apply { writeText("val a = 1") })
        panel.runCurrentScript()
        drainEdt()

        panel.resetSession()

        assertEquals("会话：—", panel.sessionText())
        assertTrue(!panel.tabHeader(0)!!.sessionMark.isVisible)
    }

    @Test
    fun `starting the execution process says what is happening and shows a moving bar`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)

        fake.currentState = ktsidle.core.SessionState.Starting
        fake.emit(ktsidle.core.SessionEvent.StateChanged(ktsidle.core.SessionState.Starting))
        drainEdt()

        val starting = statusLine(panel)
        assertTrue("首次" in starting && "4 秒" in starting, starting)
        assertTrue(panel.busyIndicatorVisible(), "a silent four-second wait needs a sign of life")

        fake.currentState = ktsidle.core.SessionState.Ready
        fake.emit(ktsidle.core.SessionEvent.StateChanged(ktsidle.core.SessionState.Ready))
        drainEdt()

        assertEquals("就绪", panel.statusText())
        assertFalse(panel.busyIndicatorVisible())
    }

    @Test
    fun `running sends the editor text to the session and shows its output`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct)
        panel.setScriptText("println(\"ok\")")
        withFile(panel)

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
        withFile(panel)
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
        withFile(panel)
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
        withFile(panel)
        queued.clear() // the warm-up queued by loadScript is not what this test is about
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
    fun `running a dirty document writes it to disk first`() {
        // ADR-0024: `__FILE__` and relative reads point at the file, so a run that used the
        // editor buffer instead would execute something nobody else can see.
        val file = File(dir, "dirty.kts").apply { writeText("val old = 0") }
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)
        panel.loadScript(file)
        panel.setScriptText("val fresh = 1")

        panel.runCurrentScript()

        assertEquals("val fresh = 1\n", file.readText(), "the document must reach disk before it runs")
        assertEquals(listOf("val fresh = 1\n"), fake.scripts)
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

    // ---- ticket 02: Stop / Restart ------------------------------------------

    @Test
    fun `stop stays clickable while a run is in flight`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) })
        withFile(panel)

        panel.runCurrentScript()
        drainEdt()

        assertTrue(panel.stopAction.isEnabled, "Stop must be the one control that stays live")
        assertFalse(panel.runAction.isEnabled)
        assertFalse(panel.resetAction.isEnabled)
    }

    @Test
    fun `stop stays clickable while a queued run waits for a fresh process`() {
        val queued = ArrayDeque<Runnable>()
        val fake = session()
        val panel = KtsIdlePanel(fake, Executor { queued.addLast(it) })
        val script = File(dir, "endless.kts").apply { writeText("while (true) {}") }
        onEdt { panel.loadScript(script) }

        panel.runCurrentScript()
        // ADR-0024: a changed run context retires the child, so the queued script spends a
        // while in Restarting. That window is exactly when a user wants to cancel.
        fake.emit(SessionEvent.StateChanged(SessionState.Restarting))
        drainEdt()

        assertTrue(panel.stopAction.isEnabled, "a script queued behind a process rebuild can still be cancelled")
    }

    @Test
    fun `a bare restart has nothing to cancel`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)

        onEdt { panel.restartAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "restart")) }
        fake.emit(SessionEvent.StateChanged(SessionState.Restarting))
        drainEdt()

        assertFalse(panel.stopAction.isEnabled, "a restart with nothing queued cannot be stopped")
    }

    @Test
    fun `stop is disabled when nothing runs`() {
        val panel = KtsIdlePanel(session(), direct)

        drainEdt()

        assertFalse(panel.stopAction.isEnabled)
    }

    // ---- ticket 13: Check --------------------------------------------------

    /**
     * ADR-0024 applies to Check too: the compiler is asked about the document *on disk*, and
     * a diagnostic has to point into the file the user is looking at. So the unsaved edit is
     * written before the compile, and the compiled source is the saved text.
     */
    @Test
    fun `checking saves the document first and compiles what is on disk`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)
        withFile(panel, "checked.kts")
        panel.setScriptText("val checked = 1")

        panel.checkCurrentScript()

        val target = File(dir, "checked.kts")
        assertEquals("val checked = 1\n", target.readText())
        assertEquals(listOf("val checked = 1\n" to target.absolutePath), fake.checks)
        assertTrue(fake.scripts.isEmpty(), "Check must not run the document: ${fake.scripts}")
        assertEquals(0, fake.resets, "Check must not reset the session")
    }

    @Test
    fun `a check with no writable scratch file compiles nothing`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)
        panel.setScriptText("val never = 1")
        panel.reportNotice = {}
        panel.scratchProvider = { throw java.io.IOException("目录只读") }
        panel.chooseSaveTarget = { null }

        panel.checkCurrentScript()

        assertTrue(fake.checks.isEmpty(), "a check must not compile a document that never reached disk")
        assertEquals("请先保存后再检查", panel.statusText())
    }

    @Test
    fun `a check during a check is disabled while stop stays live`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) })
        withFile(panel)

        panel.checkCurrentScript()
        drainEdt()

        assertFalse(panel.checkAction.isEnabled, "a second check would compile a stale snapshot")
        assertFalse(panel.runAction.isEnabled)
        assertTrue(panel.stopAction.isEnabled, "Stop must not go grey because of a Check")
    }

    @Test
    fun `check is reachable from the run menu and bound to ctrl f9`() {
        val panel = KtsIdlePanel(session(), direct)

        val accelerator = panel.checkAction.getValue(javax.swing.Action.ACCELERATOR_KEY)
        assertTrue(accelerator.toString().contains("F9"), "expected Ctrl+F9, got $accelerator")

        val runMenu = (0 until panel.menuBar.menuCount)
            .map { panel.menuBar.getMenu(it) }
            .first { it.text == "运行" }
        val labels = (0 until runMenu.menuComponentCount)
            .mapNotNull { runMenu.getMenuComponent(it) as? javax.swing.JMenuItem }
            .map { it.text }
        assertTrue("检查（只编译）" in labels, "the Run menu does not offer Check: $labels")
    }

    // ---- ticket 11: status bar position, zoom and Help ----------------------

    /** S8 asks for `Ln 12, Col 5`, both 1-based. */
    @Test
    fun `the status bar follows the caret`() {
        val panel = KtsIdlePanel(session(), direct)

        onEdt { panel.currentTab().editor.placeCaret(1, 1) }
        assertEquals("Ln 1, Col 1", panel.positionText())

        onEdt { panel.setScriptText("val a = 1\nval bb = 2\n") }
        onEdt { panel.currentTab().editor.placeCaret(2, 5) }
        assertEquals("Ln 2, Col 5", panel.positionText())
    }

    /** Each tab owns its caret, so the number has to belong to the tab in front. */
    @Test
    fun `switching tabs shows the position of the tab that came forward`() {
        val panel = KtsIdlePanel(session(), direct)
        // A file-backed first tab: since ADR-0033 a second document needs the first to have
        // a name, and this test is about carets, not about naming.
        withFile(panel)
        onEdt { panel.setScriptText("val first = 1\nval second = 2\n") }
        onEdt { panel.currentTab().editor.placeCaret(2, 4) }

        onEdt { panel.newScript() }
        onEdt { panel.setScriptText("val fresh = 1\n") }
        onEdt { panel.currentTab().editor.placeCaret(1, 3) }
        assertEquals("Ln 1, Col 3", panel.positionText())

        onEdt { panel.selectTab(0) }

        assertEquals("Ln 2, Col 4", panel.positionText(), "the first tab kept its own caret")
    }

    /**
     * ADR-0043: the zoom was per-editor, so a new tab silently went back to 14 pt while the
     * one the user had adjusted stayed big.
     */
    @Test
    fun `a new tab opens at the size the window was left at`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)

        onEdt { panel.zoomBy(2) }
        val zoomed = panel.editorView().fontSize
        onEdt { panel.newScript() }

        assertEquals(zoomed, panel.editorView().fontSize, "the new tab fell back to the default size")
        assertEquals(16, zoomed)
    }

    @Test
    fun `zooming one tab resizes every other tab`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)
        onEdt { panel.newScript() }

        onEdt { panel.selectTab(0) }
        onEdt { panel.zoomBy(3) }
        onEdt { panel.selectTab(1) }

        assertEquals(17, panel.editorView().fontSize, "the tab in the background kept the old size")
    }

    @Test
    fun `the console follows the zoom and stays one point under the text`() {
        val panel = KtsIdlePanel(session(), direct)
        assertEquals(13, panel.consoleFontSize(), "the console used to be a fixed 13 pt")

        onEdt { panel.zoomBy(2) }

        assertEquals(15, panel.consoleFontSize())
        assertEquals(panel.editorView().fontSize - 1, panel.consoleFontSize())
    }

    @Test
    fun `zooming says the size and reset puts it back`() {
        val panel = KtsIdlePanel(session(), direct)

        onEdt { panel.zoomBy(1) }
        assertEquals("字号 15 pt", panel.statusText())

        onEdt { panel.resetFontSize() }
        assertEquals("字号 14 pt", panel.statusText())
        assertEquals(14, panel.editorView().fontSize)
    }

    @Test
    fun `a stored size is applied to the tab and the console it opens with`() {
        val stored = TextSize(MemorySettings(mapOf(TextSize.KEY to "18")))
        val panel = KtsIdlePanel(session(), direct, textSize = stored)

        assertEquals(18, panel.editorView().fontSize)
        assertEquals(17, panel.consoleFontSize())
    }

    @Test
    fun `help opens the kotlin documentation`() {
        val panel = KtsIdlePanel(session(), direct)
        var opened: java.net.URI? = null
        panel.openBrowser = { opened = it }

        onEdt { panel.openKotlinDocs() }

        assertEquals(java.net.URI.create("https://kotlinlang.org/docs/home.html"), opened)
    }

    /**
     * S8: "no browser" must produce a message, not a dead keystroke. The address is printed
     * so the user can still get there by hand.
     */
    @Test
    fun `a failed browser launch explains itself instead of going quiet`() {
        val panel = KtsIdlePanel(session(), direct)
        val notices = mutableListOf<String>()
        panel.reportNotice = { notices += it }
        panel.openBrowser = { throw UnsupportedOperationException("当前系统没有可用的浏览器") }

        onEdt { panel.openKotlinDocs() }

        assertEquals(1, notices.size, notices.toString())
        assertTrue("无法打开浏览器" in notices.single(), notices.single())
        assertTrue("kotlinlang.org" in notices.single(), "the address must be shown: ${notices.single()}")
    }

    @Test
    fun `the help menu exists and lists the kotlin docs entry`() {
        val panel = KtsIdlePanel(session(), direct)

        val helpMenu = (0 until panel.menuBar.menuCount)
            .map { panel.menuBar.getMenu(it) }
            .firstOrNull { it.text == "帮助" }
        assertTrue(helpMenu != null, "there is no Help menu")
        val labels = (0 until helpMenu!!.menuComponentCount)
            .mapNotNull { helpMenu.getMenuComponent(it) as? javax.swing.JMenuItem }
            .map { it.text }
        assertTrue("Kotlin 文档" in labels, labels.toString())
    }

    @Test
    fun `stopping tells the user the variables were discarded`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct)
        panel.setScriptText("1")
        withFile(panel)
        panel.runCurrentScript()

        onEdt { panel.stopAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "stop")) }
        drainEdt()

        assertEquals(1, fake.stops)
        assertTrue(panel.consoleText().contains("变量已清空"), panel.consoleText())
    }

    @Test
    fun `restart is a separate entry point from reset`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)

        onEdt { panel.restartAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "restart")) }

        assertEquals(1, fake.stops)
        assertEquals(0, fake.resets)
    }

    @Test
    fun `status bar follows the session state`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)

        fake.emit(SessionEvent.StateChanged(SessionState.Restarting))
        drainEdt()
        assertTrue("重启" in panel.statusText(), panel.statusText())

        fake.emit(SessionEvent.StateChanged(SessionState.Unavailable("端口被占用")))
        drainEdt()
        assertTrue("端口被占用" in panel.statusText(), panel.statusText())

        fake.emit(SessionEvent.StateChanged(SessionState.Ready))
        drainEdt()
        assertEquals("就绪", panel.statusText())
    }

    /**
     * Ticket v6-02 end to end: the action asks the session, the popup appears, Enter replaces
     * the prefix. The `JWindow` is skipped headless; what matters is the text it leaves behind.
     */
    @Test
    fun `Ctrl+Space then Enter inserts the chosen completion`() {
        val fake = session().apply { completionNames = listOf("greeting") }
        val panel = KtsIdlePanel(fake, direct)
        onEdt { panel.setScriptText("gre") }
        onEdt { panel.editorView().placeCaret(3) }

        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }

        assertEquals(listOf(""), fake.completions, "a bare prefix asks the session namespace")
        assertTrue(panel.completionVisible(), "Ctrl+Space must show the list")
        assertEquals(listOf("greeting"), panel.completionShown())

        onEdt { panel.editorView().pressKeyCode(KeyEvent.VK_ENTER) }
        assertEquals("greeting", panel.scriptText())
        assertFalse(panel.completionVisible())
    }

    @Test
    fun `Esc closes completions without editing the line`() {
        val fake = session().apply { completionNames = listOf("greeting") }
        val panel = KtsIdlePanel(fake, direct)
        onEdt { panel.setScriptText("gre") }
        onEdt { panel.editorView().placeCaret(3) }
        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }

        onEdt { panel.editorView().pressKeyCode(KeyEvent.VK_ESCAPE) }

        assertEquals("gre", panel.scriptText())
        assertFalse(panel.completionVisible())
    }

    /** Ticket v6-03: Ctrl+backslash paints the core's string; `)` closes it. */
    @Test
    fun `Ctrl+backslash shows and a closing parenthesis hides the call tip`() {
        val fake = session().apply { callTipAnswer = "fun greet(name: String)" }
        val panel = KtsIdlePanel(fake, direct)
        onEdt { panel.setScriptText("greet(") }
        onEdt { panel.editorView().placeCaret(6) }

        onEdt { panel.callTipAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "tip")) }

        assertEquals(listOf("greet"), fake.callTipRequests)
        assertTrue(panel.callTipVisible())
        assertEquals("fun greet(name: String)", panel.callTipShown())

        onEdt {
            panel.editorView().placeCaret(6)
            panel.editorView().type(")")
        }
        drainEdt()
        assertFalse(panel.callTipVisible())
    }

    /** The two popups sit on the same caret, so opening one has to close the other. */
    @Test
    fun `opening a call tip closes the completion list`() {
        val fake = session().apply {
            completionNames = listOf("greeting")
            callTipAnswer = "fun greet(name: String)"
        }
        val panel = KtsIdlePanel(fake, direct)
        onEdt { panel.setScriptText("greet(") }
        onEdt { panel.editorView().placeCaret(6) }
        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }
        assertTrue(panel.completionVisible())

        onEdt { panel.callTipAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "tip")) }

        assertFalse(panel.completionVisible(), "two JWindows at the caret would overlap")
        assertTrue(panel.callTipVisible())
    }

    /** A late answer for a caret that has moved belongs to a line the user already left. */
    @Test
    fun `a completion that returns after the caret moved is not shown`() {
        val fake = session().apply { completionNames = listOf("greeting") }
        val queued = mutableListOf<Runnable>()
        val panel = KtsIdlePanel(fake, Executor { queued += it })
        onEdt { panel.setScriptText("gre") }
        onEdt { panel.editorView().placeCaret(3) }
        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }
        onEdt { panel.editorView().placeCaret(0) }
        queued.forEach { it.run() }
        drainEdt()

        assertFalse(panel.completionVisible(), "the list was asked for a caret that no longer exists")
    }

    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: T? = null
        SwingUtilities.invokeAndWait { outcome = block() }
        @Suppress("UNCHECKED_CAST")
        return outcome as T
    }

    // ---- ticket 03: multiline shell -----------------------------------------

    @Test
    fun `an incomplete submission continues instead of failing`() {
        val fake = FakeSession(evaluation = { text ->
            if (text.trimEnd().endsWith("=")) ExecutionResult("", "", incomplete = true)
            else ExecutionResult("", "", value = "42", valueType = "kotlin.Int")
        })
        val panel = KtsIdlePanel(fake, direct)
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
        val panel = KtsIdlePanel(fake, direct)
        val block = "val a = 1\nval b = 2\nprintln(a + b)"

        panel.replInputArea().setInput(block)
        panel.replInputArea().pressEnter()
        drainEdt()

        assertEquals(listOf(block), fake.expressions)
    }

    @Test
    fun `clicking an earlier shell line loads it without running it`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct)
        panel.submitRepl("1 + 1")
        drainEdt()
        val before = panel.consoleText()

        onEdt { panel.consoleView().clickAt(before.indexOf("1 + 1")) }
        drainEdt()

        assertEquals("1 + 1", panel.replInputArea().inputText())
        assertEquals(before, panel.consoleText(), "a click must not add output")
        assertEquals(listOf("1 + 1"), fake.expressions, "a click must not evaluate again")
    }

    // ---- ticket 04: diagnostics, frames and jumps ---------------------------

    private fun failing() = ScriptDiagnostic(
        message = "IllegalStateException: kaboom",
        line = 2,
        frames = listOf(ScriptFrame("Line_0_main", "boom", "Line_0.main.kts", 2, isUserCode = true))
    )

    @Test
    fun `a failing run paints its diagnostics onto the editor`() {
        val panel = KtsIdlePanel(FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(failing()))), direct)
        panel.setScriptText("val a = 1\nboom()\n")
        withFile(panel)

        panel.runCurrentScript()
        drainEdt()

        assertTrue(panel.consoleText().contains("IllegalStateException: kaboom"), panel.consoleText())
        assertTrue(panel.editorView().errorRanges().isNotEmpty(), "the failing line should be marked")
    }

    @Test
    fun `clicking a console frame reveals that line in the editor`() {
        val panel = KtsIdlePanel(FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(failing()))), direct)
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
        val panel = KtsIdlePanel(FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(elsewhere))), direct)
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
        val panel = KtsIdlePanel(fake, direct)
        panel.loadScript(file)

        panel.runCurrentScript()

        assertEquals(file.absolutePath, fake.lastPath)
    }

    // ---- ticket 08: run with arguments --------------------------------------

    private fun panelWithArgs(
        fake: FakeSession = session(),
        settings: Settings = MemorySettings()
    ) = KtsIdlePanel(fake, direct, RunArguments(settings), StandardInput(settings))

    /**
     * Test seam for the run dialog: answers the argument line, leaves standard input empty.
     * Cases that need both use [promptInputs] instead.
     */
    private fun KtsIdlePanel.promptArguments(block: (String) -> String?) {
        argumentsPrompt = { initial, _ -> block(initial)?.let { ScriptDialogs.RunInputs(it, "") } }
    }

    /** Test seam for the run dialog: answers both fields; null cancels. */
    private fun KtsIdlePanel.promptInputs(block: (String, String) -> ScriptDialogs.RunInputs?) {
        argumentsPrompt = block
    }

    @Test
    fun `run with arguments hands the standard input to the session`() {
        val fake = session()
        val panel = panelWithArgs(fake)
        withFile(panel)
        panel.promptInputs { _, _ -> ScriptDialogs.RunInputs("--flag", "3\n1 2 3\n") }

        panel.runWithArguments()

        assertEquals("3\n1 2 3\n", fake.lastStdin, "the input travels with the request, not the arguments")
        assertEquals(listOf("--flag"), fake.lastArgs)
    }

    @Test
    fun `plain run reuses the input the document was last run with`() {
        val fake = session()
        val panel = panelWithArgs(fake)
        withFile(panel)
        panel.promptInputs { _, _ -> ScriptDialogs.RunInputs("", "keep me\n") }
        panel.runWithArguments()

        panel.runCurrentScript()

        assertEquals("keep me\n", fake.lastStdin, "F5 is the same document, so it is the same input")
        assertEquals(emptyList<String>(), fake.lastArgs, "F5 must not resurrect the dialog's arguments")
    }

    @Test
    fun `two tabs keep their own standard input while switching back and forth`() {
        val a = File(dir, "stdin-a.kts").apply { writeText("println(readln())") }
        val b = File(dir, "stdin-b.kts").apply { writeText("println(readln())") }
        var shown: String? = null
        val panel = panelWithArgs()

        panel.loadScript(a)
        panel.promptInputs { _, _ -> ScriptDialogs.RunInputs("", "from-a\n") }
        panel.runWithArguments()

        panel.loadScript(b)
        panel.promptInputs { _, initial ->
            shown = initial
            ScriptDialogs.RunInputs("", "from-b\n")
        }
        panel.runWithArguments()

        assertEquals("", shown, "another document must not inherit this one's input")

        panel.selectTab(0)
        panel.promptInputs { _, initial ->
            shown = initial
            null
        }
        panel.runWithArguments()
        assertEquals("from-a\n", shown)

        panel.selectTab(1)
        panel.promptInputs { _, initial ->
            shown = initial
            null
        }
        panel.runWithArguments()
        assertEquals("from-b\n", shown)
    }

    @Test
    fun `run with arguments hands the parsed list to the session`() {
        val fake = session()
        val panel = panelWithArgs(fake)
        withFile(panel)
        panel.promptArguments { "\"a b\" c" }

        panel.runWithArguments()

        assertEquals(listOf("a b", "c"), fake.lastArgs, "quotes must protect the space, not reach the core")
        assertEquals(listOf(panel.scriptText()), fake.scripts)
    }

    @Test
    fun `the dialog opens with this document's line, never another one's`() {
        val settings = MemorySettings()
        val input = File(dir, "input.kts").apply { writeText("println(1)") }
        val other = File(dir, "other.kts").apply { writeText("println(2)") }
        val line = "\"a b\" --flag"
        var shown: String? = null

        val panel = panelWithArgs(settings = settings)
        panel.loadScript(input)
        panel.promptArguments { initial ->
            shown = initial
            line
        }
        panel.runWithArguments()

        assertEquals("", shown, "the first dialog has nothing to prefill")

        panel.loadScript(other)
        panel.promptArguments { initial ->
            shown = initial
            null
        }
        panel.runWithArguments()

        assertEquals("", shown, "another document must not inherit what this one was run with")

        panel.selectTab(0)
        panel.promptArguments { initial ->
            shown = initial
            null
        }
        panel.runWithArguments()

        assertEquals(line, shown, "the raw text comes back, quotes and all")
    }

    @Test
    fun `two tabs keep their own lines while switching back and forth`() {
        val a = File(dir, "a.kts").apply { writeText("println(1)") }
        val b = File(dir, "b.kts").apply { writeText("println(2)") }
        var shown: String? = null
        val panel = panelWithArgs()

        panel.loadScript(a)
        panel.promptArguments { "--from-a" }
        panel.runWithArguments()

        panel.loadScript(b)
        panel.promptArguments { initial ->
            shown = initial
            "--from-b"
        }
        panel.runWithArguments()

        assertEquals("", shown, "switching tabs must not carry the other tab's line over")

        panel.selectTab(0)
        panel.promptArguments { initial ->
            shown = initial
            null
        }
        panel.runWithArguments()
        assertEquals("--from-a", shown)

        panel.selectTab(1)
        panel.promptArguments { initial ->
            shown = initial
            null
        }
        panel.runWithArguments()
        assertEquals("--from-b", shown)
    }

    @Test
    fun `arguments follow a document saved under a new name`() {
        val settings = MemorySettings()
        val target = File(dir, "saved-later.kts")
        var shown: String? = null

        val first = panelWithArgs(settings = settings)
        first.scratchProvider = { source -> File(dir, "scratch.kts").apply { writeText(source) } }
        first.promptArguments { "--keep me" }
        first.runWithArguments()
        // An untitled document keeps its line in memory only (ADR-0030); Save As is what
        // gives it a path, and the line moves to that path's key.
        first.chooseSaveTarget = { target }
        first.saveScript()

        val second = panelWithArgs(settings = settings)
        second.loadScript(target)
        second.promptArguments { initial ->
            shown = initial
            null
        }
        second.runWithArguments()

        assertEquals("--keep me", shown, "the line was written under the path the document ended up with")
    }

    @Test
    fun `closing a tab keeps its line for the next open`() {
        val target = File(dir, "reopen.kts").apply { writeText("println(1)") }
        var shown: String? = null
        val panel = panelWithArgs()

        panel.loadScript(target)
        panel.promptArguments { "--remembered" }
        panel.runWithArguments()
        panel.closeCurrentTab()

        panel.loadScript(target)
        panel.promptArguments { initial ->
            shown = initial
            null
        }
        panel.runWithArguments()

        assertEquals("--remembered", shown, "closing a tab is not the user forgetting its arguments")
    }

    @Test
    fun `cancelling the dialog leaves the document's line alone`() {
        val target = File(dir, "cancel-args.kts").apply { writeText("println(1)") }
        var shown: String? = null
        val panel = panelWithArgs()

        panel.loadScript(target)
        panel.promptArguments { "--kept" }
        panel.runWithArguments()

        panel.promptArguments { null }
        panel.runWithArguments()

        panel.promptArguments { initial ->
            shown = initial
            null
        }
        panel.runWithArguments()

        assertEquals("--kept", shown, "'do not run this time' is not 'change the arguments'")
    }

    @Test
    fun `cancelling the argument dialog runs nothing`() {
        val fake = session()
        val panel = panelWithArgs(fake)
        withFile(panel)
        panel.promptArguments { null }

        panel.runWithArguments()

        assertTrue(fake.scripts.isEmpty(), "cancel must not reach the core")
    }

    @Test
    fun `the document reaches disk before the argument dialog opens`() {
        // Otherwise the dialog could be answered for a document that never becomes runnable.
        val file = File(dir, "dirty-args.kts").apply { writeText("val old = 0") }
        val panel = panelWithArgs()
        panel.loadScript(file)
        panel.setScriptText("val fresh = 1")
        var onDiskAtPrompt: String? = null

        panel.promptArguments {
            onDiskAtPrompt = file.readText()
            ""
        }
        panel.runWithArguments()

        assertEquals("val fresh = 1\n", onDiskAtPrompt)
    }

    @Test
    fun `run with arguments is disabled while a run is in flight`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) })
        withFile(panel)
        queued.clear()

        panel.runCurrentScript()
        drainEdt()

        assertFalse(panel.runWithArgumentsAction.isEnabled)
    }

    // ---- ticket 09: several documents in one window -------------------------

    @Test
    fun `a new tab starts empty and leaves the first one alone`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)
        panel.setScriptText("val a = 1")

        panel.newScript()

        assertEquals(2, panel.tabCount())
        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())

        panel.selectTab(0)
        assertEquals("val a = 1", panel.scriptText(), "the first document must survive a new tab")
    }

    // ---- ADR-0033: one untitled document at a time --------------------------

    @Test
    fun `new tab on the blank one just says so`() {
        val panel = KtsIdlePanel(session(), direct)

        panel.newScript()

        assertEquals(1, panel.tabCount(), "a second blank page shows nothing the first one does not")
        assertEquals("已有一个空白文档", panel.statusText())
    }

    @Test
    fun `a nameless document with work must be named before a second one opens`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val kept = 1")
        panel.chooseSaveTarget = { null }

        panel.newScript()

        assertEquals(1, panel.tabCount())
        assertEquals("val kept = 1", panel.scriptText(), "cancel must not cost the work")
        assertEquals("未命名文档只能有一个：请先为它命名", panel.statusText())
    }

    @Test
    fun `naming it first is what buys the second tab`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val kept = 1")
        panel.chooseSaveTarget = { File(dir, "kept.kts") }

        panel.newScript()

        assertEquals(2, panel.tabCount())
        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
        panel.selectTab(0)
        assertEquals("kept.kts — KTS IDLE", panel.documentTitle())
        assertEquals("val kept = 1\n", panel.scriptText(), "the buffer now matches the file it was saved to")
    }

    @Test
    fun `closing an untitled tab deletes the scratch file it borrowed`() {
        val panel = KtsIdlePanel(session(), direct)
        val scratch = File(dir, "borrowed.kts")
        panel.scratchProvider = { source -> scratch.apply { writeText(source) } }
        panel.setScriptText("val gone = 1")
        panel.runCurrentScript()
        drainEdt()
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        panel.closeTab(panel.currentTab())

        assertFalse(scratch.exists(), "the scratch file outlived the document that borrowed it")
        assertEquals(1, panel.tabCount(), "closing the only tab still leaves a blank document")
    }

    @Test
    fun `a scratch file stays while a run still needs it`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) })
        val scratch = File(dir, "in-flight.kts")
        panel.scratchProvider = { source -> scratch.apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        assertTrue(panel.isBusy, "a queued run should leave the panel busy")
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        panel.closeTab(panel.currentTab())

        assertTrue(scratch.exists(), "deleting the source mid-compile would fail the run")
    }

    /**
     * Ticket v4-02: closing the window while a script ran used to kill it without a word.
     * `confirmCloseAll` only looked at dirty tabs, and the shutdown hook closes the session
     * unconditionally.
     */
    @Test
    fun `quitting while a script runs asks first and a cancel keeps the window`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) })
        panel.scratchProvider = { source -> File(dir, "quitting.kts").apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        assertTrue(panel.isBusy, "the run is queued, so the panel is busy")
        var asked = 0
        panel.quitRunningPrompt = { asked++; false }

        assertFalse(panel.confirmQuit(), "cancel keeps the window open")

        assertEquals(1, asked)
    }

    @Test
    fun `confirming the quit falls through to the dirty tabs`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) })
        panel.scratchProvider = { source -> File(dir, "quitting.kts").apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        var askedRun = 0
        var askedTab = 0
        panel.quitRunningPrompt = { askedRun++; true }
        panel.confirmClosePrompt = { askedTab++; CloseChoice.DISCARD }

        assertTrue(panel.confirmQuit())

        assertEquals(1, askedRun, "the run is asked about first")
        assertEquals(1, askedTab, "and the unsaved document is still asked about")
    }

    @Test
    fun `quitting with nothing running does not ask about a run`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val idle = 1")
        var askedRun = 0
        panel.quitRunningPrompt = { askedRun++; true }
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        assertTrue(panel.confirmQuit())

        assertEquals(0, askedRun, "an idle window must not gain a new dialog")
    }

    @Test
    fun `a script waiting for input is described as waiting`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) })
        panel.scratchProvider = { source -> File(dir, "waiting.kts").apply { writeText(source) } }
        panel.setScriptText("val busy = 1")
        panel.runCurrentScript()
        onEdt { panel.waitingForInput(true) }
        var waiting: Boolean? = null
        panel.quitRunningPrompt = { waiting = it; false }

        panel.confirmQuit()

        assertEquals(true, waiting, "the dialog has to say the script is waiting, not just running")
    }

    @Test
    fun `each tab keeps its own undo history`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)

        panel.editorView().type("alpha")
        panel.newScript()
        panel.editorView().type("beta")

        assertEquals("beta", panel.scriptText())

        panel.selectTab(0)
        assertEquals("alpha", panel.scriptText())
        panel.editorView().undo()
        assertEquals("", panel.scriptText(), "undo in the first tab reverts the first tab's edit")

        panel.selectTab(1)
        assertEquals("beta", panel.scriptText(), "the second tab's history is its own")
    }

    @Test
    fun `every tab carries a close button next to its title`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)
        panel.newScript()

        val header = panel.tabHeader(1)
        assertTrue(header != null, "the second tab has no strip component")
        assertEquals("×", header!!.closeButton.text)
        assertEquals(panel.tabTitles()[1], header.titleLabel.text)
    }

    @Test
    fun `the close button closes the tab it sits on, not the one in front`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)
        panel.setScriptText("first")
        panel.newScript()
        panel.setScriptText("second")
        // Both tabs are unsaved at this point; closing one must not raise the real dialog.
        panel.confirmClosePrompt = { CloseChoice.DISCARD }
        onEdt { panel.selectTab(0) }

        onEdt { panel.tabHeader(1)!!.closeButton.doClick() }

        assertEquals(1, panel.tabCount())
        assertEquals("first", panel.scriptText(), "the tab in front must survive a neighbour's ×")
        assertEquals(0, panel.selectedTabIndex())
    }

    @Test
    fun `the close button still asks about unsaved edits`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)
        panel.newScript()
        onEdt { panel.selectTab(1) }
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.CANCEL }

        onEdt { panel.tabHeader(1)!!.closeButton.doClick() }

        assertEquals(2, panel.tabCount(), "cancel must leave the tab in place")
    }

    @Test
    fun `clicking a tab header brings that tab forward`() {
        val panel = KtsIdlePanel(session(), direct)
        withFile(panel)
        panel.newScript()
        onEdt { panel.selectTab(1) }

        onEdt {
            val label = panel.tabHeader(0)!!.titleLabel
            label.dispatchEvent(
                java.awt.event.MouseEvent(label, java.awt.event.MouseEvent.MOUSE_PRESSED, 0L, 0, 1, 1, 1, false, 1)
            )
        }

        assertEquals(0, panel.selectedTabIndex())
    }

    @Test
    fun `a renamed tab updates the header without touching the text`() {
        val file = File(dir, "header.kts")
        file.writeText("val a = 1")
        val panel = KtsIdlePanel(session(), direct)
        panel.loadScript(file)

        panel.setScriptText("val a = 2")

        assertEquals("* header.kts", panel.tabHeader(0)!!.titleLabel.text)
        assertEquals("* header.kts", panel.tabTitles()[0])
    }

    @Test
    fun `closing a dirty tab asks first and cancel keeps everything`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.CANCEL }

        assertFalse(panel.closeCurrentTab())
        assertEquals(1, panel.tabCount())
        assertEquals("dirty", panel.scriptText())
    }

    @Test
    fun `discarding closes the tab and only the last close creates a fresh one`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.DISCARD }

        assertTrue(panel.closeCurrentTab())
        assertEquals(1, panel.tabCount(), "the window never ends up with zero documents")
        assertEquals("", panel.scriptText())
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `a cancelled save dialog keeps the tab open and still dirty`() {
        // Ticket 09: "保存 → 在文件选择器里取消" must not close a tab that was never saved.
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("dirty")
        panel.confirmClosePrompt = { CloseChoice.SAVE }
        panel.chooseSaveTarget = { null }

        assertFalse(panel.closeCurrentTab())
        assertEquals(1, panel.tabCount())
        assertTrue(panel.documentTitle().startsWith("* "), panel.documentTitle())
    }

    @Test
    fun `saving on close writes the file and clears the marker`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val kept = 1")
        val target = File(dir, "kept.kts")
        panel.confirmClosePrompt = { CloseChoice.SAVE }
        panel.chooseSaveTarget = { target }

        assertTrue(panel.closeCurrentTab())

        assertEquals("val kept = 1\n", File(dir, "kept.kts").readText())
        assertEquals(1, panel.tabCount(), "closing the only tab leaves an empty one behind")
        assertEquals("未命名 — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `opening three files keeps all three tabs`() {
        val panel = KtsIdlePanel(session(), direct)
        val files = (1..3).map { index ->
            File(dir, "doc$index.kts").apply { writeText("val v$index = $index") }
        }

        files.forEach { panel.loadScript(it) }

        val titles = panel.tabTitles()
        files.forEach { file ->
            assertTrue(file.name in titles, "$titles is missing ${file.name}")
        }
    }

    @Test
    fun `opening the same file twice selects the tab instead of duplicating it`() {
        val panel = KtsIdlePanel(session(), direct)
        val file = File(dir, "once.kts").apply { writeText("val once = 1") }

        panel.loadScript(file)
        panel.newScript()
        val withBlank = panel.tabCount()
        panel.loadScript(file)

        assertEquals(withBlank, panel.tabCount(), "a second open must reuse the tab, not add one")
        assertEquals("once.kts — KTS IDLE", panel.documentTitle())
    }

    /**
     * Ticket 24: on a case-insensitive file system the chooser can hand back a different
     * spelling of a file that is already open. Two tabs would mean two buffers, and edits
     * in one would never reach the other.
     */
    @Test
    fun `opening the same file in another case reuses its tab`() {
        assumeTrue(isWindows, "the case-insensitive file system is the subject of this test")
        val panel = KtsIdlePanel(session(), direct)
        val file = File(dir, "Case.kts").apply { writeText("val cased = 1") }

        panel.loadScript(file)
        panel.loadScript(File(file.absolutePath.uppercase()))

        assertEquals(1, panel.tabCount())
    }

    @Test
    fun `closing the window asks about every dirty tab and stops on cancel`() {
        val panel = KtsIdlePanel(session(), direct)
        val asked = mutableListOf<String>()
        withFile(panel)
        panel.setScriptText("first")
        panel.newScript()
        panel.setScriptText("second")
        panel.confirmClosePrompt = { tab ->
            asked += tab.editor.text()
            CloseChoice.CANCEL
        }

        assertFalse(panel.confirmCloseAll())
        assertEquals(2, panel.tabCount(), "a cancel must leave every tab in place")
        assertEquals(listOf("second"), asked, "the last tab is asked about first")

        panel.confirmClosePrompt = { CloseChoice.DISCARD }
        assertTrue(panel.confirmCloseAll())
    }

    @Test
    fun `a diagnostic from another tab switches to the tab that owns the file`() {
        val owner = File(dir, "owner.kts").apply { writeText("val owner = 1\n") }
        val other = File(dir, "other-tab.kts").apply { writeText("val other = 2\n") }
        val elsewhere = ScriptDiagnostic(
            message = "boom",
            line = 1,
            frames = listOf(ScriptFrame("Line_0_main", "boom", "owner.kts", 1, isUserCode = true))
        ).copy(path = owner.absolutePath)
        val panel = KtsIdlePanel(
            FakeSession(scriptResult = ExecutionResult("", "", errors = listOf(elsewhere))),
            direct
        )

        panel.loadScript(other)
        panel.loadScript(owner)
        panel.loadScript(other) // `other` stays selected while its run reports a fault in `owner`
        panel.runCurrentScript()
        drainEdt()

        onEdt { panel.consoleView().clickAt(panel.consoleText().indexOf("owner.kts:1")) }

        assertEquals("owner.kts — KTS IDLE", panel.documentTitle(), "the click must select the owner tab")
        assertEquals(1, panel.editorView().selectionLine())
    }

    @Test
    fun `tab titles truncate long names and mark unsaved edits`() {
        val panel = KtsIdlePanel(session(), direct)
        val long = File(dir, "a-very-long-script-name-for-the-tab-bar.kts").apply { writeText("1") }

        panel.loadScript(long)
        val title = panel.tabTitles().first { it.contains("very-long") }

        assertTrue(title.length <= 20, "'$title' is longer than a tab should be")
        assertTrue(title.endsWith("…"), "'$title' should be truncated, not silently cut")

        panel.setScriptText("2")
        assertTrue(panel.tabTitles().any { it.startsWith("* ") }, panel.tabTitles().toString())
    }

    // ---- ticket 10: file safety --------------------------------------------

    private fun panelWithStore(settings: Settings = MemorySettings()) = KtsIdlePanel(
        session(),
        direct,
        RunArguments(settings),
        standardInput = StandardInput(settings),
        recentFiles = RecentFiles(settings)
    )

    @Test
    fun `a file changed outside is offered for reload when its tab comes back`() {
        val file = File(dir, "external.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.newScript()
        file.writeText("val v = 2 // edited elsewhere")
        panel.externalChangePrompt = { ExternalChangeChoice.RELOAD }

        panel.selectTab(0)

        assertEquals("val v = 2 // edited elsewhere", panel.scriptText())
        assertEquals("external.kts — KTS IDLE", panel.documentTitle(), "a reload is not an edit")
    }

    @Test
    fun `keeping the buffer does not ask again for the same change`() {
        val file = File(dir, "keep.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.newScript()
        file.writeText("val v = 2 // edited elsewhere")
        var asked = 0
        panel.externalChangePrompt = {
            asked++
            ExternalChangeChoice.KEEP
        }

        panel.selectTab(0)
        assertEquals("val v = 1", panel.scriptText())

        panel.selectTab(1)
        panel.selectTab(0)

        assertEquals(1, asked, "the same disk state must not be reported twice")
    }

    @Test
    fun `saving over an externally changed file asks first`() {
        val file = File(dir, "overwrite.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        var asked = false
        panel.overwritePrompt = { _, deleted ->
            asked = true
            assertFalse(deleted, "the file still exists")
            OverwriteChoice.OVERWRITE
        }

        assertTrue(panel.saveScript())

        assertTrue(asked, "a save that overwrites someone else's edit must ask")
        assertEquals("val v = 1 // mine\n", file.readText())
    }

    @Test
    fun `discarding the save leaves the other version on disk`() {
        val file = File(dir, "discard.kts").apply { writeText("val v = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        panel.overwritePrompt = { _, _ -> OverwriteChoice.DISCARD }

        assertFalse(panel.saveScript())

        assertEquals("val v = 9 // theirs", file.readText())
        assertTrue(panel.documentTitle().startsWith("* "), "the buffer is still unsaved")
    }

    @Test
    fun `choosing save as keeps the original and rebinds the tab`() {
        val file = File(dir, "kept-original.kts").apply { writeText("val v = 1") }
        val elsewhere = File(dir, "copy-target.kts")
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        file.writeText("val v = 9 // theirs")
        panel.overwritePrompt = { _, _ -> OverwriteChoice.SAVE_AS }
        panel.chooseSaveTarget = { elsewhere }

        assertFalse(panel.saveScript(), "the original save path was abandoned")

        assertEquals("val v = 9 // theirs", file.readText())
        assertEquals("val v = 1 // mine\n", elsewhere.readText())
        assertEquals("copy-target.kts — KTS IDLE", panel.documentTitle())
    }

    @Test
    fun `a deleted file offers save as instead of silently recreating it`() {
        val file = File(dir, "vanished.kts").apply { writeText("val v = 1") }
        val replacement = File(dir, "rescued.kts")
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val v = 1 // mine")
        assertTrue(file.delete())
        var sawDeleted = false
        panel.overwritePrompt = { _, deleted ->
            sawDeleted = deleted
            OverwriteChoice.SAVE_AS
        }
        panel.chooseSaveTarget = { replacement }

        panel.saveScript()

        assertTrue(sawDeleted, "a missing file is a different question from a changed one")
        assertEquals("val v = 1 // mine\n", replacement.readText())
        assertFalse(file.exists(), "the deleted file must not come back")
    }

    @Test
    fun `save copy as writes a copy and leaves the binding alone`() {
        val original = File(dir, "bound.kts").apply { writeText("val a = 1") }
        val copy = File(dir, "snapshot.kts")
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        panel.chooseSaveTarget = { copy }

        panel.saveCopyAs()

        assertEquals("val a = 2", copy.readText())
        assertEquals("val a = 1", original.readText(), "Save Copy As must not write the original")
        assertEquals("* bound.kts — KTS IDLE", panel.documentTitle(), "the buffer still has unsaved edits")

        panel.saveScript()
        assertEquals("val a = 2\n", original.readText(), "a later save still goes to the bound file")
    }

    /**
     * Ticket v4-01. `JFileChooser` in save mode hands back a `File` without checking whether
     * it exists, and `confirmOverwrite` deliberately skipped every path that was not the
     * tab's own — so "save as" onto yesterday's copy replaced it in silence.
     */
    @Test
    fun `saving onto an existing file asks before replacing it`() {
        val original = File(dir, "mine.kts").apply { writeText("val a = 1") }
        val target = File(dir, "yesterday.kts").apply { writeText("val old = 1") }
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        var asked = 0
        panel.replacePrompt = { file, _, _ ->
            asked++
            assertEquals("yesterday.kts", file.name)
            false
        }

        panel.saveScriptTo(target)

        assertEquals(1, asked, "an existing target must be confirmed once")
        assertEquals("val old = 1", target.readText(), "cancel must leave the other file alone")
        assertEquals("* mine.kts — KTS IDLE", panel.documentTitle(), "the tab stays where it was")
    }

    @Test
    fun `confirming the replacement writes and rebinds the tab`() {
        val original = File(dir, "mine.kts").apply { writeText("val a = 1") }
        val target = File(dir, "yesterday.kts").apply { writeText("val old = 1") }
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        panel.replacePrompt = { _, _, _ -> true }

        panel.saveScriptTo(target)

        assertEquals("val a = 2\n", target.readText())
        assertEquals("yesterday.kts — KTS IDLE", panel.documentTitle(), "the tab followed the save")
        assertEquals("val a = 1", original.readText(), "the old file is not the one being written")
    }

    @Test
    fun `a save to a path that does not exist yet asks nothing`() {
        val file = File(dir, "fresh.kts").apply { writeText("val a = 1") }
        val target = File(dir, "brand-new.kts")
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val a = 2")
        var asked = 0
        panel.replacePrompt = { _, _, _ -> asked++; true }

        panel.saveScriptTo(target)

        assertEquals(0, asked)
        assertEquals("val a = 2\n", target.readText())
    }

    /** The tab's own file is `confirmOverwrite`'s question, not this one's. */
    @Test
    fun `saving a document over its own file does not ask to replace it`() {
        val file = File(dir, "self.kts").apply { writeText("val a = 1") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("val a = 2")
        var asked = 0
        panel.replacePrompt = { _, _, _ -> asked++; true }

        assertTrue(panel.saveScript())

        assertEquals(0, asked)
        assertEquals("val a = 2\n", file.readText())
    }

    @Test
    fun `save copy as asks before replacing an existing copy`() {
        val original = File(dir, "bound.kts").apply { writeText("val a = 1") }
        val copy = File(dir, "snapshot.kts").apply { writeText("val previous = 1") }
        val panel = panelWithStore()
        panel.loadScript(original)
        panel.setScriptText("val a = 2")
        panel.chooseSaveTarget = { copy }
        var verb: String? = null
        panel.replacePrompt = { _, said, _ ->
            verb = said
            false
        }

        panel.saveCopyAs()

        assertEquals("副本", verb, "the dialog says which action would replace the file")
        assertEquals("val previous = 1", copy.readText(), "cancel must not touch the copy")
        assertEquals("* bound.kts — KTS IDLE", panel.documentTitle())
    }

    /**
     * Ticket v4-04: the console's 「另存为…」 hands the transcript to the same overwrite guard
     * a script save uses — a console dump is still a file that can already exist.
     */
    @Test
    fun `saving the console writes its text behind the overwrite guard`() {
        val target = File(dir, "console.txt").apply { writeText("old") }
        val panel = KtsIdlePanel(session(), direct)
        panel.chooseConsoleTarget = { target }
        onEdt { panel.consolePane().appendOutput("hello from the console\n") }
        var asked = 0
        panel.replacePrompt = { file, verb, _ ->
            asked++
            assertEquals("console.txt", file.name)
            assertEquals("另存控制台", verb)
            true
        }

        panel.saveConsoleAs()

        assertEquals(1, asked, "an existing file must be confirmed")
        assertTrue(target.readText().contains("hello from the console"), target.readText())
        assertTrue(panel.statusText().contains("已保存"), panel.statusText())
    }

    @Test
    fun `jump from the console reaches a tab by bare file name`() {
        val file = File(dir, "demo.kts").apply {
            writeText((1..9).joinToString("\n") { "val v$it = $it" } + "\n")
        }
        val panel = KtsIdlePanel(session(), direct)
        panel.loadScript(file)
        onEdt { panel.consolePane().appendOutput("failed in demo.kts:5\n") }
        val console = panel.consolePane()

        onEdt { console.menu().refreshAt(onEdt { console.text() }.indexOf("demo.kts")) }
        onEdt { console.menu().click("转到 file:line") }

        assertEquals(5, panel.editorView().caretLine(), "the console text names the file, not its path")
    }

    @Test
    fun `recent files list the newest first and drop files that vanished`() {
        val settings = MemorySettings()
        val first = File(dir, "first.kts").apply { writeText("1") }
        val second = File(dir, "second.kts").apply { writeText("2") }
        val panel = panelWithStore(settings)

        panel.loadScript(first)
        panel.loadScript(second)

        // The label is "1 <absolute path>": the number is a position, the path is the identity
        // (ticket v5-10). Asserting on the path keeps this test about ordering, not formatting.
        assertEquals(
            listOf(second.absolutePath, first.absolutePath),
            panel.recentItems().map { it.text.substringAfter(' ') }
        )
        assertEquals(listOf("1", "2"), panel.recentItems().map { it.text.substringBefore(' ') })

        assertTrue(first.delete())
        var notice: String? = null
        panel.reportNotice = { notice = it }
        panel.recentItems().first { it.text.endsWith("first.kts") }.doClick()

        assertTrue(notice != null && "不存在" in notice, "clicking a missing file must say so: $notice")
        assertEquals(
            listOf(second.absolutePath),
            panel.recentItems().map { it.text.substringAfter(' ') }
        )
    }

    // ---- ticket v5-10: the menu names the path, not just the file ------------

    /**
     * Two scripts called `main.kts` in different directories used to be two identical menu
     * rows, distinguishable only by hovering for the tooltip. IDLE prints the absolute path;
     * that is the one piece of information a "recent files" list exists to carry.
     */
    @Test
    fun `two files with the same name are told apart by their directory`() {
        val settings = MemorySettings()
        val left = File(dir, "left/main.kts").apply { parentFile.mkdirs(); writeText("1") }
        val right = File(dir, "right/main.kts").apply { parentFile.mkdirs(); writeText("2") }
        val panel = panelWithStore(settings)

        panel.loadScript(left)
        panel.loadScript(right)

        val texts = panel.recentItems().map { it.text }
        assertEquals(2, texts.size)
        assertEquals(texts.toSet().size, texts.size, "two rows must not read the same: $texts")
        assertTrue(texts[0].contains(left.absolutePath) || texts[0].contains(right.absolutePath))
        assertTrue(texts[1].contains(left.absolutePath) || texts[1].contains(right.absolutePath))
    }

    /**
     * Twenty-one entries need twenty-one distinct leading numbers, which is exactly why IDLE's
     * table is `1234567890ABCDEFGHIJK` and not a decimal counter (tickets v5-09, v5-10).
     */
    @Test
    fun `the position numbers run 1 to 9 then 0 then A to K`() {
        val settings = MemorySettings()
        val panel = panelWithStore(settings)
        val files = (1..11).map { File(dir, "n$it.kts").apply { writeText("$it") } }

        files.forEach { panel.loadScript(it) }

        // Newest first, so the last file opened carries number 1.
        assertEquals(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "A"),
            panel.recentItems().map { it.text.substringBefore(' ') }
        )
    }

    @Test
    fun `an empty recent list says so without a number`() {
        val panel = panelWithStore(MemorySettings())

        assertEquals(listOf("（暂无）"), panel.recentItems().map { it.text })
    }

    @Test
    fun `a failed save reports the reason instead of claiming success`() {
        val file = File(dir, "readonly.kts").apply { writeText("old") }
        val panel = panelWithStore()
        panel.loadScript(file)
        panel.setScriptText("new")
        assertTrue(file.setWritable(false))
        var reported: String? = null
        panel.reportError = { reported = it }
        try {
            assertFalse(panel.saveScript())
        } finally {
            file.setWritable(true)
        }

        assertTrue(reported != null && "无法保存" in reported, "the user has to learn why: $reported")
        assertTrue(panel.statusText().startsWith("保存失败"), panel.statusText())
        assertEquals("old", file.readText())
        assertEquals(listOf("readonly.kts"), dir.list()!!.filter { it.startsWith("readonly") }.sorted())
    }

    // ---- ticket 05: find, replace, go to line, region edits ----------------

    private fun panelWithText(text: String, name: String = "edit.kts"): KtsIdlePanel {
        val panel = KtsIdlePanel(session(), direct)
        val file = File(dir, name).apply { writeText(text) }
        panel.loadScript(file)
        return panel
    }

    @Test
    fun `ctrl-f selects the first match and counts the rest`() {
        val panel = panelWithText("foo bar\nfoo baz\n")
        panel.showFind(replacing = false)

        panel.findBarView().setQuery("foo")
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "next"))

        assertEquals("foo", panel.editorView().selectedText())
        assertEquals(1, panel.editorView().selectionLine())
        assertEquals("1/2", panel.findBarView().counterText())
        assertEquals(2, panel.editorView().matchRanges().size, "every match should be highlighted")
    }

    @Test
    fun `f3 walks forward and wraps`() {
        val panel = panelWithText("foo\nfoo\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")

        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals(1, panel.editorView().selectionLine())
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals(2, panel.editorView().selectionLine())
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals(1, panel.editorView().selectionLine(), "after the last match the search wraps")
    }

    @Test
    fun `with wrapping off f3 stops at the last match and says so`() {
        val panel = panelWithText("foo\nfoo\nfoo\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        onEdt { panel.findBarView().wrapBoxView().doClick() }

        repeat(3) {
            panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        }
        assertEquals(3, panel.editorView().selectionLine(), "three presses land on the third match")

        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))

        assertEquals(3, panel.editorView().selectionLine(), "the last match is the end, not a turn-around")
        assertEquals("3/3", panel.findBarView().counterText())
        assertEquals("已到文件尾，未环绕", panel.statusText(), "stopping silently would read as a bug")
    }

    @Test
    fun `shift-f3 starts at the caret and walks up`() {
        val panel = panelWithText("foo\nfoo\nfoo\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        onEdt { panel.editorView().placeCaret(5) } // end of the second line

        panel.findPreviousAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "prev"))

        assertEquals(2, panel.editorView().selectionLine(), "the nearest match above the caret, not the last one")
    }

    @Test
    fun `shift-f3 with nothing above wraps to the last match unless wrapping is off`() {
        val panel = panelWithText("foo\nfoo\nfoo\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        onEdt { panel.editorView().placeCaret(0) }

        panel.findPreviousAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "prev"))
        assertEquals(3, panel.editorView().selectionLine(), "wrapping on: the search continues from the bottom")

        onEdt {
            panel.editorView().placeCaret(0)
            panel.findBarView().wrapBoxView().doClick()
            panel.findBarView().setQuery("foo") // a new search, so the caret decides again
        }
        panel.findPreviousAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "prev"))

        assertEquals(0, panel.editorView().caretOffset(), "wrapping off: the caret stays where it was")
        assertEquals("已到文件开头，未环绕", panel.statusText())
    }

    @Test
    fun `replace all rewrites every match and undoes in one step`() {
        val panel = panelWithText("foo bar\nfoo baz\n")
        panel.showFind(replacing = true)
        panel.findBarView().setQuery("foo")
        panel.findBarView().setReplacement("qux")

        panel.findBarView().let { bar -> bar.onReplaceAll() }

        assertEquals("qux bar\nqux baz\n", panel.scriptText())
        assertEquals("已替换 2 处", panel.statusText())

        panel.editorView().undo()
        assertEquals("foo bar\nfoo baz\n", panel.scriptText(), "one undo must take the whole replacement back")
    }

    @Test
    fun `replace all expands groups when the regex box is checked`() {
        val panel = panelWithText("a.b(c)\nx.y(z)\n")
        panel.showFind(replacing = true)
        panel.findBarView().setQuery("(\\w+)\\.(\\w+)\\((\\w+)\\)")
        onEdt { panel.findBarView().regexBoxView().doClick() }
        panel.findBarView().setReplacement("\\2(\\1, \\3)")

        panel.findBarView().let { bar -> bar.onReplaceAll() }

        assertEquals("b(a, c)\ny(x, z)\n", panel.scriptText())

        panel.editorView().undo()
        assertEquals("a.b(c)\nx.y(z)\n", panel.scriptText(), "one undo must take all of it back")
    }

    @Test
    fun `a broken pattern is reported in the counter instead of the event thread`() {
        val panel = panelWithText("val a = 1\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("(\\w+")
        onEdt { panel.findBarView().regexBoxView().doClick() }

        assertTrue("模式错误" in panel.findBarView().counterText(), panel.findBarView().counterText())
        assertEquals("val a = 1\n", panel.scriptText(), "nothing was edited")
    }

    // ---- ticket v5-04: the bar looks where the keyboard is -------------------

    @Test
    fun `ctrl-f with the keyboard in the console searches the console`() {
        val panel = panelWithText("foo bar\n")
        panel.consoleHasFocus = { true }
        onEdt { panel.consoleView().appendOutput("foo one\nfoo two\n") }

        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")

        assertEquals("0/2", panel.findBarView().counterText(), "only the console's two hits count")
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "next"))
        assertEquals("foo", panel.consoleView().find.selection())
        assertEquals("1/2", panel.findBarView().counterText())
        assertEquals(0, panel.editorView().matchRanges().size, "the tab behind the console keeps no marks")
    }

    @Test
    fun `f3 walks the console matches and wraps`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.consoleHasFocus = { true }
        onEdt { panel.consoleView().appendOutput("hit 1\nhit 2\n") }
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("hit")

        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals("1/2", panel.findBarView().counterText())
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals("2/2", panel.findBarView().counterText())
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals("1/2", panel.findBarView().counterText(), "after the last match the search wraps")
    }

    @Test
    fun `ctrl-h in the console does not offer a replace row`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.consoleHasFocus = { true }

        panel.showFind(replacing = true)

        assertFalse(panel.findBarView().isReplacing(), "the console is read-only; there is nowhere to replace into")
        assertEquals("控制台只读，没有替换", panel.statusText(), "the status line says why, without a dialog")
    }

    @Test
    fun `shift-f3 walks the console matches backwards`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.consoleHasFocus = { true }
        onEdt { panel.consoleView().appendOutput("hit 1\nhit 2\n") }
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("hit")

        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals("2/2", panel.findBarView().counterText())

        panel.findPreviousAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "p"))
        assertEquals("1/2", panel.findBarView().counterText())
    }

    @Test
    fun `ctrl-f3 uses what is selected in the console`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.consoleHasFocus = { true }
        onEdt {
            panel.consoleView().appendOutput("alpha beta beta\n")
            panel.consoleView().selectRange(6, 10)
        }

        panel.findSelectionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "sel"))

        assertEquals("beta", panel.findBarView().query())
        assertEquals("beta", panel.consoleView().find.selection())
        assertEquals("2/2", panel.findBarView().counterText(), "the caret sits at the end of the selection, so the other `beta` is next")
    }

    @Test
    fun `ctrl-g in the console does not move the editor behind it`() {
        val panel = panelWithText("one\ntwo\nthree\n")
        panel.consoleHasFocus = { true }
        var asked = false
        panel.linePrompt = { asked = true; "2" }

        panel.goToLine()

        assertFalse(asked, "the console has no line numbers, so there is nothing to ask for")
        assertEquals(1, panel.editorView().selectionLine(), "the editor behind the console must not move")
        assertTrue("控制台" in panel.statusText(), panel.statusText())
    }

    @Test
    fun `folded output is not searched until the fold is opened`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.consoleHasFocus = { true }
        // The head is one line and the tail keeps the newest 49, so the hidden middle of a
        // 60-line run is lines 2..11 — the needle has to sit there, not in the tail.
        val body = (1..60).joinToString("") { i -> if (i == 5) "needle\n" else "line $i\n" }
        onEdt { panel.consoleView().appendOutput(body) }
        val folded = settle(panel.consoleView())
        assertFalse(folded.contains("needle"), "the middle should be folded away")
        assertTrue("已折叠" in folded, "the console is supposed to be folded here")

        panel.showFind(replacing = false)
        panel.findBarView().setQuery("needle")
        assertEquals("0/0", panel.findBarView().counterText(), "a folded middle is not in the document")

        val hint = folded.indexOf("已折叠")
        onEdt { panel.consoleView().toggleFoldAt(hint) }

        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "next"))
        assertEquals("needle", panel.consoleView().find.selection())
    }

    @Test
    fun `go to line accepts a line or a line and column`() {
        val panel = panelWithText("one\ntwo\nthree\n")
        panel.linePrompt = { "2:3" }

        panel.goToLine()

        assertEquals(2, panel.editorView().selectionLine())
    }

    @Test
    fun `go to a line that does not exist reports instead of moving`() {
        val panel = panelWithText("one\ntwo\n")
        panel.linePrompt = { "9999" }
        var notice: String? = null
        panel.reportNotice = { notice = it }

        panel.goToLine()

        assertEquals(1, panel.editorView().selectionLine(), "the caret must stay where it was")
        assertTrue(notice != null && "9999" in notice, "the user needs to hear about it: $notice")
    }

    @Test
    fun `comment toggles the selected block and leaves blank lines alone`() {
        val panel = panelWithText("a = 1\n\nb = 2\n")
        panel.editorView().select(0 until panel.scriptText().length)

        panel.commentAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "comment"))
        assertEquals("// a = 1\n\n// b = 2\n", panel.scriptText())

        panel.commentAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "comment"))
        assertEquals("a = 1\n\nb = 2\n", panel.scriptText())
    }

    @Test
    fun `tab indents every line of the selection`() {
        val panel = panelWithText("a\n\nb\n")
        panel.editorView().select(0 until panel.scriptText().length)

        panel.indentAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "indent"))
        assertEquals("    a\n\n    b\n", panel.scriptText())

        panel.outdentAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "outdent"))
        assertEquals("a\n\nb\n", panel.scriptText())
    }

    @Test
    fun `saving strips trailing whitespace from the document and can be undone`() {
        val panel = panelWithText("a = 1   \n")
        val file = panel.currentTab().file!!

        panel.saveScript()

        assertEquals("a = 1\n", file.readText())
        panel.editorView().undo()
        assertEquals("a = 1   \n", panel.scriptText(), "the cleanup must be an edit, not a write-time trick")
    }

    @Test
    fun `with the switch off saving keeps trailing whitespace`() {
        val panel = panelWithText("a = 1   \n")
        val file = panel.currentTab().file!!
        panel.trimOnSave = false

        panel.saveScript()

        assertEquals("a = 1   \n", file.readText())
    }

    // ---- ticket 32: a file that is not UTF-8 --------------------------------

    @Test
    fun `a non utf-8 file is refused instead of opened with replacement characters`() {
        val file = File(dir, "gbk.kts")
        file.writeBytes("// 中文注释".toByteArray(charset("GBK")))
        val panel = KtsIdlePanel(session(), direct)
        var reported = ""
        panel.reportError = { reported = it }

        panel.loadScript(file)

        assertEquals(1, panel.tabCount(), "no tab may be created for a file that was not read")
        assertEquals("", panel.scriptText())
        assertTrue(reported.contains("UTF-8"), "the message has to name the problem: $reported")
    }

    // ---- ticket 33: line endings --------------------------------------------

    @Test
    fun `saving a crlf file keeps every break crlf`() {
        val panel = panelWithText("val a = 1\r\nval b = 2\r\n", name = "crlf.kts")
        val file = panel.currentTab().file!!

        panel.setScriptText("val a = 1\nval b = 2\nval c = 3")
        panel.saveScript()

        assertEquals("val a = 1\r\nval b = 2\r\nval c = 3\r\n", file.readText())
    }

    @Test
    fun `saving an lf file adds the missing final newline`() {
        val panel = panelWithText("val a = 1", name = "lf.kts")
        val file = panel.currentTab().file!!

        panel.saveScript()

        assertEquals("val a = 1\n", file.readText())
        assertEquals("val a = 1\n", panel.scriptText(), "the buffer has to match what was written")
    }

    // ---- ticket 34: the file disappeared ------------------------------------

    @Test
    fun `a deleted file is reported instead of being silently recreated`() {
        val panel = panelWithText("val a = 1\n", name = "gone.kts")
        panel.currentTab().file!!.delete()
        var asked = 0
        panel.fileDeletedPrompt = { asked++; DeletedChoice.KEEP }

        panel.checkExternalChanges()

        assertEquals(1, asked)
        assertEquals("val a = 1\n", panel.scriptText(), "keeping must not touch the buffer")

        panel.checkExternalChanges()
        assertEquals(1, asked, "keeping is an answer; do not ask again")
    }

    @Test
    fun `closing a deleted file's tab does it without asking to save a clean document`() {
        val panel = panelWithText("val a = 1\n", name = "gone.kts")
        panel.currentTab().file!!.delete()
        panel.fileDeletedPrompt = { DeletedChoice.CLOSE }

        panel.checkExternalChanges()

        assertEquals(1, panel.tabCount(), "the last tab is replaced by a blank one")
        assertEquals("", panel.scriptText())
    }

    // ---- ticket 37: a window at rest is not starting -------------------------

    /**
     * ADR-0039. The status bar used to say "正在启动执行进程…" from the moment the window
     * opened, because the core's initial state was `Starting`; with nothing to spawn there
     * was never an event to clear it, so it stayed on screen until the user ran something.
     */
    @Test
    fun `an untouched window reports ready, not a warm-up that never began`() {
        val fake = session()
        fake.currentState = SessionState.NotStarted
        val panel = KtsIdlePanel(fake, direct)

        assertEquals("就绪", panel.statusText())
        assertFalse(panel.busyIndicatorVisible(), "nothing is being spawned, so nothing may spin")
    }

    // ---- ticket 39: find the selection --------------------------------------

    @Test
    fun `ctrl-f3 searches for the selected word and jumps to the next one`() {
        val panel = panelWithText("alpha beta alpha")
        panel.editorView().select(0 until 5)

        panel.findSelection()

        assertEquals("alpha", panel.findBarView().query())
        assertTrue(panel.findBarView().isVisible, "the bar says what is being searched")
        assertEquals(16, panel.editorView().caretOffset(), "the second occurrence is next")
        assertEquals("alpha", panel.editorView().selectedText())
    }

    @Test
    fun `ctrl-f3 without a selection says what to do instead of searching nothing`() {
        val panel = panelWithText("alpha beta alpha")
        var notice: String? = null
        panel.reportNotice = { notice = it }

        panel.findSelection()

        assertTrue(notice != null && "选中" in notice, "the user needs a hint: $notice")
        assertFalse(panel.findBarView().isVisible, "an empty search must not open the bar")
        assertEquals("", panel.findBarView().query())
    }

    @Test
    fun `ctrl-f3 refuses a selection that spans lines`() {
        val panel = panelWithText("one\ntwo\n")
        panel.editorView().select(0 until 7)
        var notice: String? = null
        panel.reportNotice = { notice = it }

        panel.findSelection()

        assertTrue(notice != null && "多行" in notice, "a single-line field cannot hold this: $notice")
        assertEquals("", panel.findBarView().query())
    }

    // ---- ticket 40: a vanished script leaves the recent menu ----------------

    @Test
    fun `a vanished script is gone from the recent menu on the next window`() {
        val settings = MemorySettings()
        val first = File(dir, "first.kts").apply { writeText("1") }
        panelWithStore(settings).loadScript(first)
        assertTrue(first.delete())

        val reopened = panelWithStore(settings)

        assertTrue(
            reopened.recentItems().none { it.text.endsWith("first.kts") },
            "a deleted script must not keep a place: ${reopened.recentItems().map { it.text }}"
        )
    }

    // ---- ticket 41: about and offline help ----------------------------------

    @Test
    fun `help is an offline document that carries the live shortcut list`() {
        val panel = KtsIdlePanel(session(), direct)
        var html: String? = null
        panel.displayHelp = { html = it }

        panel.openHelp()

        val document = html.orEmpty()
        assertTrue("快捷键" in document, "the document must have a shortcut section")
        assertTrue("F5" in document, "a shortcut the menu binds must be in it: $document")
        assertTrue("已知限制" in document, document)
    }

    @Test
    fun `about goes through the dialog the panel was given`() {
        val panel = KtsIdlePanel(session(), direct)
        var shown = 0
        panel.displayAbout = { shown++ }

        panel.openAbout()

        assertEquals(1, shown)
    }

    // ---- ADR-0038: a mixed file says so before the save rewrites every line ----

    @Test
    fun `opening a file with mixed line endings says so in the status bar`() {
        val file = File(dir, "mixed.kts").apply { writeText("val a = 1\nval b = 2\r\n") }
        val panel = KtsIdlePanel(session(), direct)

        onEdt { panel.loadScript(file) }

        assertTrue("混合行尾" in panel.statusText(), panel.statusText())
        assertTrue("CRLF" in panel.statusText(), "the message must name what a save will write")
    }

    @Test
    fun `a file with one convention opens without a line-ending warning`() {
        val file = File(dir, "lf.kts").apply { writeText("val a = 1\n") }
        val panel = KtsIdlePanel(session(), direct)

        onEdt { panel.loadScript(file) }

        assertEquals("已打开 lf.kts", panel.statusText())
    }

    // ---- ticket 04: the line-number column -----------------------------------

    @Test
    fun `line numbers are on before anyone asks`() {
        assertTrue(KtsIdlePanel(session(), direct).lineNumbersVisible())
    }

    @Test
    fun `turning line numbers off applies to every tab, not just the front one`() {
        val panel = KtsIdlePanel(session(), direct)
        val file = File(dir, "first.kts").apply { writeText("val a = 1") }
        onEdt { panel.loadScript(file) }
        panel.newScript()

        panel.setLineNumbers(false)

        assertFalse(panel.lineNumbersVisible())
        panel.selectTab(0)
        assertFalse(panel.lineNumbersVisible(), "the background tab kept its column")
        panel.newScript()
        panel.selectTab(1)
        assertFalse(panel.lineNumbersVisible(), "a tab opened later came back with line numbers")
    }

    @Test
    fun `the choice survives a restart`() {
        val store = MemorySettings()
        val first = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store))
        first.setLineNumbers(false)

        val second = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store))

        assertFalse(second.lineNumbersVisible(), "a new window ignored the stored preference")
    }

    // ---- ticket 01: Find in Files --------------------------------------------

    @Test
    fun `alt-f3 seeds the search with the document's directory, pattern and word`() {
        val file = File(dir, "seed.kts").apply { writeText("val greeting = 1") }
        val panel = KtsIdlePanel(
            session(), direct, searchPreferences = SearchPreferences(MemorySettings())
        )
        onEdt { panel.loadScript(file) }
        var seen: FindInFilesWindow.FindInFilesRequest? = null
        panel.displayFindInFiles = { seen = it }

        onEdt { panel.openFindInFiles() }

        val request = seen ?: error("the dialog was never asked to open")
        assertEquals(dir.absolutePath, request.directory.absolutePath)
        assertEquals("*.kts", request.glob)
        assertEquals("val", request.query, "the word under the caret should seed the query")
    }

    @Test
    fun `the last searched directory wins over the document's own`() {
        val elsewhere = File(dir, "lib").apply { mkdirs() }
        val store = MemorySettings()
        SearchPreferences(store).directory = elsewhere
        val file = File(dir, "seed.kts").apply { writeText("val a = 1") }
        val panel = KtsIdlePanel(
            session(), direct, searchPreferences = SearchPreferences(store)
        )
        onEdt { panel.loadScript(file) }
        var seen: FindInFilesWindow.FindInFilesRequest? = null
        panel.displayFindInFiles = { seen = it }

        onEdt { panel.openFindInFiles() }

        assertEquals(elsewhere.absolutePath, seen!!.directory.absolutePath)
    }

    @Test
    fun `a hit opens the file it names and puts the caret on the line`() {
        val target = File(dir, "hit.kts").apply { writeText("one\ntwo") }
        val panel = KtsIdlePanel(session(), direct)

        onEdt { panel.openHit(FileHit(target, 2, 2, "two")) }

        assertEquals("one\ntwo", panel.scriptText())
        assertTrue(panel.positionText().startsWith("Ln 2"), panel.positionText())
    }

    // ---- ticket 03: context help ---------------------------------------------

    @Test
    fun `shift-f1 looks up the word under the caret`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val greeting = 1")
        panel.editorView().placeCaret(8)
        var opened: java.net.URI? = null
        panel.openBrowser = { opened = it }

        panel.contextHelp()

        assertTrue(opened != null, "nothing was opened")
        assertTrue("greeting" in opened.toString(), opened.toString())
        assertTrue("greeting" in panel.statusText(), panel.statusText())
    }

    @Test
    fun `shift-f1 on whitespace says so instead of opening anything`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val a = 1")
        // Column 8 sits on a space with a non-word character on both sides; the caret adjacent
        // to an identifier still counts as being on it (that is the point of the anchor rule).
        panel.editorView().placeCaret(7)
        var opened = false
        panel.openBrowser = { opened = true }

        panel.contextHelp()

        assertEquals(false, opened)
        assertTrue("没有可查的词" in panel.statusText(), panel.statusText())
    }

    @Test
    fun `a bare number is not looked up`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val a = 42")
        panel.editorView().placeCaret(9)
        var opened = false
        panel.openBrowser = { opened = true }

        panel.contextHelp()

        assertEquals(false, opened)
    }

    @Test
    fun `a missing browser prints the address instead of failing silently`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("val greeting = 1")
        panel.editorView().placeCaret(8)
        panel.openBrowser = { throw UnsupportedOperationException("没有浏览器") }

        panel.contextHelp()
        drainEdt()

        assertTrue("无法打开浏览器" in panel.consoleText(), panel.consoleText())
        assertTrue("kotlinlang.org" in panel.consoleText(), panel.consoleText())
    }

    // ---- ticket 05: zoom height ----------------------------------------------

    @Test
    fun `zoom height without a window is a no-op, not a crash`() {
        val panel = KtsIdlePanel(session(), direct)

        panel.toggleZoomHeight()

        assertEquals("", panel.scriptText())
    }

    // ---- ticket 02: the block-context strip ----------------------------------

    @Test
    fun `the context strip is on before anyone asks`() {
        assertTrue(KtsIdlePanel(session(), direct).codeContextVisible())
    }

    @Test
    fun `turning the context strip off applies to every tab and survives a restart`() {
        val store = MemorySettings()
        val panel = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store))
        val file = File(dir, "first.kts").apply { writeText("val a = 1") }
        onEdt { panel.loadScript(file) }
        panel.newScript()

        panel.setCodeContext(false)

        assertFalse(panel.codeContextVisible())
        panel.selectTab(0)
        assertFalse(panel.codeContextVisible(), "the background tab kept its strip")
        assertFalse(KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store)).codeContextVisible())
    }

    // ---- ticket 06: the settings dialog -------------------------------------

    @Test
    fun `the dialog opens on the values in force`() {
        val panel = KtsIdlePanel(session(), direct)
        onEdt { panel.zoomBy(3) }
        var seen: EditorSettings? = null
        panel.editSettings = { current ->
            seen = current
            null
        }

        onEdt { panel.openSettings() }

        assertEquals(17, seen?.fontSize, "the dialog has to show the size the window is actually at")
        assertEquals(4, seen?.indentWidth)
        assertTrue(seen?.lineNumbers ?: false)
        assertTrue(seen?.trimOnSave ?: false)
    }

    @Test
    fun `a font size picked in the dialog reaches every text surface`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.editSettings = { current -> current.copy(fontSize = 20) }

        onEdt { panel.openSettings() }

        assertEquals(20, panel.editorView().fontSize)
        assertEquals(19, panel.consoleFontSize(), "the console follows, one point under the text")
        assertEquals("设置已保存", panel.statusText())
    }

    /**
     * The one setting whose effect is invisible until the next keystroke, so it is tested
     * through the keystroke: after choosing 2, Enter on `fun main() {` must add two spaces —
     * and the tab in front must be the one that changed, not only the one opened later.
     */
    @Test
    fun `an indent width of two is used by the next Enter`() {
        val panel = panelWithText("fun main() {")
        panel.editSettings = { current -> current.copy(indentWidth = 2) }

        onEdt { panel.openSettings() }
        onEdt {
            panel.editorView().moveCaretTo(panel.scriptText().length)
            panel.editorView().pressKeyCode(KeyEvent.VK_ENTER)
        }

        assertEquals("fun main() {\n  ", panel.scriptText())
        assertEquals(2, panel.indentWidth())
    }

    @Test
    fun `an indent width set now is the one a new tab opens with`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.editSettings = { current -> current.copy(indentWidth = 8) }

        onEdt { panel.openSettings() }
        onEdt { panel.newScript() }

        assertEquals(8, panel.indentWidth())
    }

    /**
     * A cancel is the dialog answering nothing. Nothing must be written: not to the editor,
     * not to the store — the next window reads the settings from that store.
     */
    @Test
    fun `cancelling the dialog writes nothing`() {
        val store = MemorySettings()
        val panel = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store))
        panel.editSettings = { null }

        onEdt { panel.openSettings() }

        assertEquals(4, panel.indentWidth())
        assertEquals(14, panel.editorView().fontSize)
        assertEquals(setOf<String>(), store.keys(), "a cancel must not touch the registry")
    }

    @Test
    fun `the dialog and the format menu share one trim setting`() {
        val store = MemorySettings()
        val panel = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store))
        panel.editSettings = { current -> current.copy(trimOnSave = false) }

        onEdt { panel.openSettings() }

        assertFalse(panel.trimOnSave)
        assertFalse(EditorPreferences(store).trimOnSave, "the next window has to see the dialog's answer")
    }

    // ---- ticket 07: printing ------------------------------------------------

    @Test
    fun `ctrl-p hands the current document to the printer`() {
        val panel = panelWithText("println(1)\n")
        val printed = mutableListOf<PrintDocument>()
        panel.printer = { FakePrinter(into = printed) }

        onEdt { panel.printAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "print")) }

        assertEquals(1, printed.size, "the printer was asked once, or not at all")
        assertEquals("println(1)\n", printed[0].text)
        assertEquals("edit.kts", printed[0].title)
    }

    /** ADR-0032: the buffer is in memory, so there is nothing to save before printing it. */
    @Test
    fun `an untitled document prints too and says it has no file`() {
        val panel = KtsIdlePanel(session(), direct)
        panel.setScriptText("println(2)")
        val printed = mutableListOf<PrintDocument>()
        panel.printer = { FakePrinter(into = printed) }

        onEdt { panel.printDocument() }

        assertEquals(PrintLayout.UNTITLED, printed.single().title)
        assertEquals("println(2)", printed.single().text)
    }

    @Test
    fun `a cancelled print dialog prints nothing and says nothing`() {
        val panel = panelWithText("println(1)\n")
        val printed = mutableListOf<PrintDocument>()
        panel.printer = { FakePrinter(accept = false, into = printed) }
        var reported = ""
        panel.reportError = { reported = it }
        val statusBefore = panel.statusText()

        onEdt { panel.printDocument() }

        assertTrue(printed.isEmpty())
        assertEquals("", reported, "a cancel is the user's own decision, not a failure")
        assertEquals(statusBefore, panel.statusText())
    }

    @Test
    fun `a refused job is reported in one sentence`() {
        val panel = panelWithText("println(1)\n")
        panel.printer = { FakePrinter(failure = PrinterException("no paper")) }
        var reported = ""
        panel.reportError = { reported = it }

        onEdt { panel.printDocument() }

        assertEquals("打印失败：no paper", reported)
    }

    @Test
    fun `a machine that cannot make a job at all is reported, not thrown`() {
        val panel = panelWithText("println(1)\n")
        panel.printer = { throw HeadlessException("no desktop") }
        var reported = ""
        panel.reportError = { reported = it }

        onEdt { panel.printDocument() }

        assertEquals("打印失败：no desktop", reported)
    }

    // ---- ADR-0046 §5: the line belongs to the script for a while -------------

    /** Polls a flag the controller posts to the event thread; the answer is the whole point. */
    /**
     * One snapshot of the status line, taken on the EDT.
     *
     * Reading it from the test thread twice around an assertion is a race: the window updates
     * the label while the first read is being decided, so `assertFalse("x" in statusText(),
     * statusText())` could test the old text and print the new one — a failure that says
     * "expected false but was true" while showing a message that plainly lacks the string.
     */
    private fun statusLine(panel: KtsIdlePanel): String = onEdt { panel.statusText() }

    private fun awaitAwaiting(panel: KtsIdlePanel, want: Boolean = true): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            drainEdt()
            if (panel.isAwaitingInput() == want) return true
            Thread.sleep(10)
        }
        return false
    }

    private fun awaitAnswer(answers: List<String>, expected: String): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            if (answers.contains(expected)) return true
            Thread.sleep(10)
        }
        return false
    }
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
            val panel = KtsIdlePanel(fake, worker)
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
            val panel = KtsIdlePanel(fake, worker)
            withFile(panel)
            panel.runCurrentScript()

            assertTrue(asked.await(5, TimeUnit.SECONDS), "the run never asked for input")
            assertTrue(awaitAwaiting(panel), "the window never offered a place to answer")

            panel.replInputArea().pressEscape()

            assertTrue(awaitAnswer(answers, "eof"), "end of input never reached the script: $answers")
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
            val panel = KtsIdlePanel(fake, worker)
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

    // ---- ADR-0046 §6: a long run folds, and the console keeps the text ------

    @Test
    fun `a run that prints 500 lines shows a folded view of it`() {
        val fake = session(stdout = (1..500).joinToString("") { "line$it\n" })
        val panel = KtsIdlePanel(fake, direct)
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
        val panel = KtsIdlePanel(fake, direct)
        withFile(panel)
        onEdt { panel.runCurrentScript() }
        drainEdt()

        val console = panel.consolePane()
        val hint = onEdt { console.text() }.indexOf("已折叠")
        assertTrue(hint > 0, "no hint to click")
        assertTrue(onEdt { console.toggleFoldAt(hint) }, "the hint did not take the click")

        val expanded = onEdt { console.text() }
        assertEquals(502, expanded.count { it == '\n' }, "500 lines plus the two separators")
        assertTrue(expanded.contains("line250\n"))
        assertEquals(onEdt { console.fullText() }, expanded, "an expanded view is the original text")
    }
}

/** Stands in for the printer: no dialog, no paper, but it records what it was given. */
private class FakePrinter(
    private val accept: Boolean = true,
    private val failure: Exception? = null,
    private val into: MutableList<PrintDocument> = mutableListOf()
) : Printer {

    override fun confirm(): Boolean = accept

    override fun print(document: PrintDocument) {
        if (failure != null) throw failure
        into += document
    }
}
