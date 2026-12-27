package ktsidle.app

import ktsidle.core.SessionEvent
import ktsidle.core.SessionState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.ActionEvent
import java.io.File
import java.util.concurrent.Executor

/**
 * What the panel asks of the session: running, stopping, restarting, checking, and the
 * REPL the user types into. The panel is the only writer of the status bar and the session
 * label, so most of these read back what the user is being told.
 */
class PanelSessionTest : PanelFixture() {

    // ---- the session label names what the run belonged to -----------------

    @Test
    fun `the session label names the file the session belongs to`() {
        val file = File(dir, "owner.kts").apply { writeText("val a = 1") }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(first)
        panel.runCurrentScript()
        drainEdt()

        onEdt { panel.loadScript(second) }

        assertTrue(panel.sessionText().contains("first.kts"), panel.sessionText())
        assertTrue(!panel.tabHeader(1)!!.sessionMark.isVisible, "a tab that never ran is not the session's")
    }

    @Test
    fun `the session label carries the arguments of the last run`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(File(dir, "args.kts").apply { writeText("val a = 1") })
        panel.promptArguments { "--input a.txt" }

        panel.runWithArguments()
        drainEdt()

        assertTrue(panel.sessionText().contains("args=[\"--input\", \"a.txt\"]"), panel.sessionText())
        assertTrue(panel.consoleText().contains("args=[\"--input\", \"a.txt\"]"), panel.consoleText())
    }

    @Test
    fun `resetting the session clears the owner and the mark`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.loadScript(File(dir, "gone.kts").apply { writeText("val a = 1") })
        panel.runCurrentScript()
        drainEdt()

        panel.resetSession()

        assertEquals("会话：—", panel.sessionText())
        assertTrue(!panel.tabHeader(0)!!.sessionMark.isVisible)
    }

    // ---- running, the repl, and the one shared session --------------------

    @Test
    fun `starting the execution process says what is happening and shows a moving bar`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))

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
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.setScriptText("println(\"ok\")")
        withFile(panel)

        panel.runCurrentScript()
        drainEdt()

        assertEquals(listOf("println(\"ok\")"), fake.scripts)
        assertTrue(panel.consoleText().contains("ok"), "console showed '${panel.consoleText()}'")
    }

    // ---- ADR-0072: the working directory a Run asks for ------------------

    @Test
    fun `running an untitled document passes the launcher directory to the session`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.scratchProvider = { source -> File(dir, "scratch.kts").apply { writeText(source) } }
        panel.setScriptText("println(1)")

        panel.runCurrentScript()
        drainEdt()

        assertEquals(System.getProperty("user.dir"), fake.lastWorkingDirectory)
    }

    @Test
    fun `running a saved document leaves the working directory to the core`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.setScriptText("println(1)")
        withFile(panel, "saved.kts")

        panel.runCurrentScript()
        drainEdt()

        assertNull(fake.lastWorkingDirectory, "the core derives the folder from the saved path")
    }

    @Test
    fun `opening a saved document warms the session without forcing a directory`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        val file = File(dir, "warm.kts").apply { writeText("val a = 1") }

        onEdt { panel.loadScript(file) }

        assertEquals(file.absolutePath, fake.prepared?.first)
        assertNull(fake.preparedWorkingDirectory)
    }

    @Test
    fun `saving a document arms the session with the core-derived directory`() {
        val fake = session()
        val target = File(dir, "armed.kts")
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val a = 1")
        panel.chooseSaveTarget = { target }

        onEdt { panel.saveScript() }

        assertEquals(target.absolutePath, fake.prepared?.first)
        assertNull(fake.preparedWorkingDirectory)
    }

    @Test
    fun `repl submits to the same session the editor ran with`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.loadScript(file)
        panel.setScriptText("val fresh = 1")

        panel.runCurrentScript()

        assertEquals("val fresh = 1\n", file.readText(), "the document must reach disk before it runs")
        assertEquals(listOf("val fresh = 1\n"), fake.scripts)
    }

    @Test
    fun `send to repl submits the caret line`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val a = 1\nprintln(a)\n")

        panel.sendSelectionToRepl()
        drainEdt()

        assertEquals(listOf("val a = 1"), fake.expressions)
        assertTrue(panel.consoleText().contains(">>> val a = 1"))
    }

    // ---- stop and restart -------------------------------------------------

    @Test
    fun `stop stays clickable while a run is in flight`() {
        val queued = ArrayDeque<Runnable>()
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))

        onEdt { panel.restartAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "restart")) }
        fake.emit(SessionEvent.StateChanged(SessionState.Restarting))
        drainEdt()

        assertFalse(panel.stopAction.isEnabled, "a restart with nothing queued cannot be stopped")
    }

    @Test
    fun `stop is disabled when nothing runs`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        drainEdt()

        assertFalse(panel.stopAction.isEnabled)
    }

    @Test
    fun `stopping tells the user the variables were discarded`() {
        val fake = session(stdout = "ok\n")
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))

        onEdt { panel.restartAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "restart")) }

        assertEquals(1, fake.stops)
        assertEquals(0, fake.resets)
    }

    // ---- check ------------------------------------------------------------

    /**
     * ADR-0024 applies to Check too: the compiler is asked about the document *on disk*, and
     * a diagnostic has to point into the file the user is looking at. So the unsaved edit is
     * written before the compile, and the compiled source is the saved text.
     */
    @Test
    fun `checking saves the document first and compiles what is on disk`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
        withFile(panel)

        panel.checkCurrentScript()
        drainEdt()

        assertFalse(panel.checkAction.isEnabled, "a second check would compile a stale snapshot")
        assertFalse(panel.runAction.isEnabled)
        assertTrue(panel.stopAction.isEnabled, "Stop must not go grey because of a Check")
    }

    @Test
    fun `check is reachable from the run menu and bound to ctrl f9`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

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

    // ---- the status bar reports the session, not the window ---------------

    @Test
    fun `status bar follows the session state`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))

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

    @Test
    fun `the encoding label stays on screen when the session status changes and follows tabs`() {
        val fake = session()
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        val gbk = File(dir, "gbk-label.kts").apply {
            writeBytes("val 名字 = 1".toByteArray(charset("GBK")))
        }
        val plain = File(dir, "plain-label.kts").apply { writeText("val a = 1\n") }
        panel.encodingPrompt = { _, _ -> true }

        onEdt { panel.loadScript(gbk) }
        assertTrue("GB18030" in panel.encodingText(), panel.encodingText())

        fake.emit(SessionEvent.StateChanged(SessionState.Ready))
        drainEdt()

        assertEquals("就绪", panel.statusText())
        assertTrue("GB18030" in panel.encodingText(), "a session message erased the encoding label")

        onEdt { panel.loadScript(plain) }
        assertTrue("UTF-8" in panel.encodingText(), panel.encodingText())

        onEdt { panel.selectTab(0) }
        assertTrue("GB18030" in panel.encodingText(), "switching tabs must show that tab's encoding")
    }

    /**
     * ADR-0039. The status bar used to say "正在启动执行进程…" from the moment the window
     * opened, because the core's initial state was `Starting`; with nothing to spawn there
     * was never an event to clear it, so it stayed on screen until the user ran something.
     */
    @Test
    fun `an untouched window reports ready, not a warm-up that never began`() {
        val fake = session()
        fake.currentState = SessionState.NotStarted
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))

        assertEquals("就绪", panel.statusText())
        assertFalse(panel.busyIndicatorVisible(), "nothing is being spawned, so nothing may spin")
    }

    // ---- run with arguments -----------------------------------------------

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
        val panel = KtsIdlePanel(session(), Executor { queued.addLast(it) }, documentIo = DocumentIo(direct))
        withFile(panel)
        queued.clear()

        panel.runCurrentScript()
        drainEdt()

        assertFalse(panel.runWithArgumentsAction.isEnabled)
    }
}
