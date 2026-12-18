package ktsidle.app

import ktsidle.core.i18n.AppLanguage
import ktsidle.app.ui.TextSize
import ktsidle.core.i18n.CoreText
import ktsidle.core.DependencyCache
import ktsidle.core.KtsSession
import ktsidle.core.SessionState
import java.awt.Robot
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.Locale
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

/**
 * End-to-end acceptance inside the launch bundle (ticket 07, ADR-0012/0022).
 *
 * It drives the real [KtsIdlePanel] through the same entry points a user touches —
 * the F5 action, Reset, and the console's REPL submission — instead of calling the
 * execution core directly. Anything less would not prove the wiring, which is the
 * one thing ticket 06 could not check without a window.
 *
 * Output stays ASCII: it is read in a cmd console that may use the OEM code page.
 */
object Acceptance {

    private const val TIMEOUT_MS = 180_000L

    /** Expectations mirror the scripts shipped in `examples/`. */
    private const val DEMO_OUTPUT = "HELLO FROM A SCRIPT FILE"
    private const val REPL_ECHO = ">>> greeting"
    private const val REPL_VALUE = "=> hello from a script file  (kotlin.String)"
    private const val RESET_ERROR = "Unresolved reference: greeting"
    private const val DEPENDENCY_OUTPUT = "dependency-resolved-and-cached"

    fun run(
        session: KtsSession,
        options: AcceptanceOptions,
        out: (String) -> Unit = ::println
    ): Int {
        // The driver is a regression test of the Chinese bundle: pin it so a checkout on an
        // English or French machine asserts the same console banners as the one that wrote it.
        CoreText.language = AppLanguage.ZH_CN
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        val problems = mutableListOf<String>()

        fun problem(message: String) {
            problems += message
            out("acceptance: $message")
        }

        fun expect(label: String, console: String, needle: String) {
            if (console.contains(needle)) {
                out("acceptance: $label")
            } else {
                problem("$label: console has no '$needle'" + tail(console))
            }
        }

        fun finish(): Int {
            out(if (problems.isEmpty()) "ACCEPTANCE OK" else "ACCEPTANCE FAILED")
            return if (problems.isEmpty()) 0 else 1
        }

        val missing = listOf(options.script, options.dependencyScript).filterNot { it.isFile }
        if (missing.isNotEmpty()) {
            missing.forEach { problem("missing example script: ${it.path} (run from the bundle root)") }
            return finish()
        }

        // ADR-0034: the driver gets a home of its own. It writes the same `.kts-idle/temp.kts`
        // an interactive window would, and a run that touched the user's real one would
        // overwrite the window they have open (or be refused by it) — neither is a
        // measurement of anything. The lock is still real: the step below claims this home a
        // second time and expects to be told no.
        val home = Files.createTempDirectory("ktsidle-acceptance").toFile()
        val instance = hold(home, ::problem) ?: return finish()
        when (val second = Instance.own(home)) {
            is Claim.Held -> {
                second.instance.close()
                problem("a second instance was allowed to claim the home")
            }
            is Claim.Taken -> out("acceptance: a second instance is refused while this one holds the home")
            is Claim.Unavailable -> problem("the second claim failed for the wrong reason: ${second.reason}")
        }

        var frame: IdleFrame? = null
        // ADR-0043/0045: the settings the window writes during this run must land somewhere
        // that is not the user's registry. Giving the panel this store is what makes the
        // "does it persist" assertions below real instead of a check of a private field.
        val store = MemorySettings()
        try {
            frame = options.screenshot?.let { target ->
                try {
                    onEdt { IdleFrame(session, store) }
                } catch (failure: Exception) {
                    problem("cannot open a window for the screenshot: ${failure.message}")
                    null
                }
            }
            val panel = frame?.panel ?: onEdt {
                KtsIdlePanel(session, textSize = TextSize(store), editorPreferences = EditorPreferences(store))
            }
            panel.scratchProvider = { source -> Scratch.write(source, home) }
            frame?.let { window -> onEdt { window.isVisible = true } }

            try {
                runSteps(panel, StepRun(options, store), out, ::problem, ::expect)
                options.screenshot?.let { target -> capture(frame, target, out, ::problem) }
            } finally {
                onEdt { frame?.dispose() }
            }
        } catch (failure: Exception) {
            problem("unexpected ${failure::class.simpleName}: ${failure.message}")
        } finally {
            instance.close()
            runCatching { home.deleteRecursively() }
        }

        return finish()
    }

    /** The instance claim, or null after saying why not (ADR-0034). */
    private fun hold(home: File, problem: (String) -> Unit): Instance? {
        val claim = Instance.own(home)
        return when (claim) {
            is Claim.Held -> claim.instance
            is Claim.Taken -> {
                val pid = Instance.holder(home)?.pid
                problem("another KTS Idle instance holds ~/.kts-idle (pid $pid); close that window and run again")
                null
            }
            is Claim.Unavailable -> {
                problem("cannot lock ~/.kts-idle: ${claim.reason}")
                null
            }
        }
    }

    /**
     * What a step run needs besides the panel: the bundle it verifies and the store the panel
     * writes its settings to. One object rather than two parameters because the reporters are
     * already three, and an argument list wide enough to wrap is one nobody reads.
     */
    private class StepRun(val options: AcceptanceOptions, val settings: MemorySettings)

    private fun runSteps(
        panel: KtsIdlePanel,
        run: StepRun,
        out: (String) -> Unit,
        problem: (String) -> Unit,
        expect: (label: String, console: String, needle: String) -> Unit
    ) {
        val options = run.options
        val store = run.settings

        fun awaitConsole(label: String): String? {
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            // File IO runs off the event thread (ADR-0058): a run may still be waiting for a
            // save or scratch write before the controller becomes busy at all.
            while (panel.isBusy || panel.ioPending()) {
                if (System.currentTimeMillis() > deadline) {
                    problem("$label timed out after ${TIMEOUT_MS / 1000}s")
                    return null
                }
                Thread.sleep(25)
            }
            onEdt {} // let console writes already queued on the event thread land
            return onEdt { panel.consoleText() }
        }

        /** Waits until every background file step has landed and its completion ran on EDT. */
        fun awaitIo(label: String) {
            val deadline = System.currentTimeMillis() + TIMEOUT_MS
            while (panel.ioPending()) {
                if (System.currentTimeMillis() > deadline) {
                    problem("$label timed out waiting for file IO after ${TIMEOUT_MS / 1000}s")
                    return
                }
                Thread.sleep(10)
            }
            onEdt {} // completions already queued on the event thread run here
        }

        /**
         * The later steps reuse one saved scratch file so the run context stays the same and
         * the execution process is not respawned between steps. (Since ADR-0032 an untitled
         * document could run on its own, but every run would share `~/.kts-idle/temp.kts`
         * and steps that expect a seeded session would each start from a cold process.)
         *
         * The source goes in through the editor and the save path, never by writing the file
         * behind the panel's back. Two reasons: since ticket 09 `loadScript` selects the tab
         * that already owns the path instead of reloading it, and since ticket 10 a file that
         * changed under an open tab raises a modal dialog — which would freeze the event
         * thread this harness drives.
         */
        val scratch = Files.createTempFile("ktsidle-acceptance", ".kts").toFile()
        onEdt { panel.loadScript(scratch) }
        awaitIo("open scratch file")

        fun useScratch(source: String) {
            // Select the scratch tab before touching the buffer: `setScriptText` and
            // `saveScript` work on whatever is current, and the current tab may well be one
            // of the shipped examples — an earlier version of this harness saved straight
            // over `examples/dependencies.kts`.
            onEdt { panel.loadScript(scratch) }
            awaitIo("select scratch file")
            if (onEdt { panel.scriptText() } != source) {
                onEdt { panel.setScriptText(source) }
            }
            if (onEdt { panel.documentTitle().startsWith("* ") }) {
                onEdt { panel.saveScript() }
                awaitIo("save scratch source")
            }
        }

        fun runAction(label: String) {
            onEdt {
                panel.runAction.actionPerformed(
                    ActionEvent(panel, ActionEvent.ACTION_PERFORMED, label)
                )
            }
        }

        /** Ticket 13: the same path a user takes with Ctrl+F9. */
        fun checkAction(label: String) {
            onEdt {
                panel.checkAction.actionPerformed(
                    ActionEvent(panel, ActionEvent.ACTION_PERFORMED, label)
                )
            }
        }

        // 1. 打开随包示例（与「文件 → 打开…」同一条路径）
        // 比对的是「本程序读进来的文本」，不是磁盘上的原始字节：装载时 CRLF 归一到 LF、
        // BOM 被剥掉（ADR-0038），所以拿 readText() 来比会随检出的行尾而变。Windows 上
        // 全新检出是 CRLF，同一个提交在这里绿、在 CI 上红——差的正是这一个等号。
        val expected = ScriptFiles.read(options.script)
        onEdt { panel.loadScript(options.script) }
        awaitIo("open ${options.script.name}")
        if (onEdt { panel.scriptText() } == expected) {
            out("acceptance: opened ${options.script.name}")
        } else {
            problem("editor does not hold the contents of ${options.script.name}")
        }

        // 2. 运行：F5 绑定的是同一个 Action
        runAction("acceptance-run")
        awaitConsole("run ${options.script.name}")?.let { expect("ran the example script", it, DEMO_OUTPUT) }

        // 3. 同一个会话里的 REPL 能看到脚本声明的变量
        if (!onEdt { panel.submitRepl("greeting") }) {
            problem("the REPL rejected the line")
        } else {
            awaitConsole("evaluate greeting")?.let { console ->
                expect("REPL echoed the input", console, REPL_ECHO)
                expect("REPL reused a script variable", console, REPL_VALUE)
            }
        }

        // 4. Reset 之后脚本变量应当消失
        onEdt { panel.resetSession() }
        awaitConsole("reset")
        if (!onEdt { panel.submitRepl("greeting") }) {
            problem("the REPL rejected the line after reset")
        } else {
            awaitConsole("evaluate after reset")?.let { console ->
                expect("reset dropped the variable", console, RESET_ERROR)
            }
        }

        // 5. 依赖示例：解析到本地 Maven 缓存
        onEdt { panel.loadScript(options.dependencyScript) }
        awaitIo("open ${options.dependencyScript.name}")
        runAction("acceptance-dependencies")
        awaitConsole("run ${options.dependencyScript.name}")?.let {
            expect("ran the dependency example", it, DEPENDENCY_OUTPUT)
        }

        val coordinate = declaredCoordinate(options.dependencyScript.readText())
        if (coordinate == null) {
            problem("${options.dependencyScript.name} declares no @file:DependsOn")
            return
        }
        val artifact = DependencyCache.local().artifact(coordinate)
        if (artifact == null) {
            problem("$coordinate is not in the local Maven cache")
            return
        }
        out("acceptance: cached $coordinate")
        val cached = stamp(artifact)

        // 5b. 再跑一次：缓存命中时不会重写磁盘上的 jar（ADR-0022）
        onEdt { panel.resetSession() }
        awaitConsole("reset before the second dependency run")
        onEdt { panel.loadScript(options.dependencyScript) }
        awaitIo("open ${options.dependencyScript.name} again")
        runAction("acceptance-dependencies-again")
        awaitConsole("run ${options.dependencyScript.name} again")?.let {
            expect("the example still runs after reset", it, DEPENDENCY_OUTPUT)
        }
        if (stamp(artifact) == cached) {
            out("acceptance: reused the cached artifact without rewriting it")
        } else {
            problem("$coordinate was rewritten on the second run, so it was not served from the cache")
        }

        // 6. 停止：死循环也停得下来，停完还能继续用（S2, ADR-0023）
        useScratch("while (true) {}")
        runAction("acceptance-endless")
        Thread.sleep(2_000) // let the child enter the loop; it cannot answer any more
        if (onEdt { panel.stopAction.isEnabled }) {
            out("acceptance: Stop stayed clickable while the script was stuck")
        } else {
            problem("Stop was disabled while a script was in flight")
        }

        onEdt { panel.stopAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "acceptance-stop")) }
        val readyAgain = awaitState(panel, 20_000)
        if (readyAgain) out("acceptance: stopped and ready again") else problem("the session never became ready after Stop")

        awaitConsole("after stop")?.let {
            expect("Stop told the user the variables were discarded", it, "变量已清空")
        }

        useScratch("""println("runs after stop")""")
        runAction("acceptance-after-stop")
        awaitConsole("run after stop")?.let {
            expect("the session still runs after a stop", it, "runs after stop")
        }

        // 7. Shell 多行（S1）：未写完的声明进入续行，补完后作为一次求值执行
        onEdt { panel.replInputArea().setInput("fun acceptanceSquare(n: Int) =") }
        onEdt { panel.replInputArea().pressEnter() }
        awaitConsole("incomplete declaration")?.let { console ->
            expect("the shell echoed the unfinished declaration", console, ">>> fun acceptanceSquare(n: Int) =")
            if (onEdt { panel.replInputArea().promptText() } == "...") {
                out("acceptance: the shell asked for more input instead of failing")
            } else {
                problem("the shell did not switch to the continuation prompt")
            }
        }

        onEdt {
            val input = panel.replInputArea()
            input.setInput(input.inputText() + "\n    n * n")
            input.pressEnter()
        }
        awaitConsole("completed declaration")?.let { console ->
            expect("the continuation line was echoed", console, "...     n * n")
            if (onEdt { panel.replInputArea().promptText() } == ">>>") {
                out("acceptance: the shell is back to a fresh line")
            } else {
                problem("the shell stayed in continuation after a complete declaration")
            }
        }

        onEdt { panel.submitRepl("acceptanceSquare(7)") }
        awaitConsole("call the continued declaration")?.let { console ->
            expect("the continued declaration is callable", console, "=> 49")
        }

        // 8. 错误跳到代码（S3）：异常给出类型与帧，点帧/点诊断回到编辑器
        useScratch("""fun acceptanceBoom(): Int { throw IllegalStateException("kaboom") }; acceptanceBoom()""")
        runAction("acceptance-runtime-error")
        awaitConsole("runtime error")?.let { console ->
            expect("the console named the exception type", console, "IllegalStateException: kaboom")
            when {
                "kotlin.script." in console -> problem("compiler frames leaked into the console")
                "  at " in console -> out("acceptance: the console listed a filtered stack frame")
                else -> problem("the console listed no stack frame")
            }

            val frame = console.indexOf(".main.kts:")
            if (frame < 0) {
                problem("the console has no file:line fragment to click")
            } else {
                onEdt { panel.consoleView().clickAt(frame) }
                val line = onEdt { panel.editorView().selectionLine() }
                if (line == 1) {
                    out("acceptance: clicking the frame revealed the failing line")
                } else {
                    problem("clicking the frame revealed line $line instead of 1")
                }
            }
        }

        // 8b. 编译错误：编辑器高亮出错行，控制台的位置可点（S3）
        useScratch("""val acceptanceBad: Int = "s"""")
        runAction("acceptance-compile-error")
        awaitConsole("compile error")?.let { console ->
            expect("the console reported the compile error with a position", console, "行 1, 列")
            if (onEdt { panel.editorView().errorRanges() }.isEmpty()) {
                problem("the editor did not mark the failing line")
            } else {
                out("acceptance: the editor marked the failing line")
            }

            val position = console.indexOf("行 1, 列")
            if (position < 0) {
                problem("the compile diagnostic has no clickable position")
            } else {
                onEdt { panel.consoleView().clickAt(position) }
                if (onEdt { panel.editorView().selectionLine() } == 1) {
                    out("acceptance: clicking the diagnostic revealed its line")
                } else {
                    problem("clicking the compile diagnostic did not reveal line 1")
                }
            }
        }

        // 9. Run with Arguments（S5）：参数只走握手，不进源码；改参数才重置（工单 08）
        useScratch("""println(args.size); println(args.joinToString("|"))""")
        var pendingArgs: String? = null
        panel.argumentsPrompt = { _, _ -> pendingArgs?.let { ScriptDialogs.RunInputs(it, "") } }

        // The child prints CRLF on Windows, so multi-line needles have to ignore the CR or
        // they would never match.
        fun expectOutput(label: String, console: String, needle: String) =
            expect(label, console.replace("\r", ""), needle)

        fun runWithArgs(text: String, label: String): String? {
            pendingArgs = text
            onEdt {
                panel.runWithArgumentsAction.actionPerformed(
                    ActionEvent(panel, ActionEvent.ACTION_PERFORMED, label)
                )
            }
            return awaitConsole(label)
        }

        runWithArgs("a b", "args-two-words")?.let { console ->
            expectOutput("two arguments reached the script", console, "2\na|b")
        }

        // Same arguments again: the process is the same process, so nothing is reset.
        val beforeSame = awaitConsole("before the repeated run") ?: ""
        runWithArgs("a b", "args-repeated")?.let { console ->
            val delta = if (console.startsWith(beforeSame)) console.substring(beforeSame.length) else console
            if ("会话已重置" in delta) {
                problem("re-running with unchanged arguments reset the session")
            } else {
                out("acceptance: unchanged arguments reused the execution process")
            }
        }

        runWithArgs("\"a b\" c", "args-quoted")?.let { console ->
            expectOutput("a quoted argument kept its space", console, "2\na b|c")
        }

        runWithArgs("x", "args-changed")?.let { console ->
            expect("changed arguments reset the session", console, "运行上下文已改变")
            expectOutput("the new argument count reached the script", console, "1\nx")
        }

        // 10. 查找、替换与区域操作（S4，工单 05）
        useScratch("val alpha = 1\nval beta = 2\nval alpha2 = 3\n")

        onEdt { panel.showFind(replacing = false) }
        onEdt { panel.findBarView().setQuery("alpha") }
        onEdt { panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "find")) }
        val found = onEdt { panel.editorView().selectedText() }
        if (found == "alpha") {
            out("acceptance: Find selected the first match")
        } else {
            problem("Find selected '$found' instead of 'alpha'")
        }

        onEdt { panel.showFind(replacing = true) }
        onEdt { panel.findBarView().setQuery("alpha") }
        onEdt { panel.findBarView().setReplacement("gamma") }
        onEdt { panel.findBarView().let { bar -> bar.onReplaceAll() } }
        val replaced = onEdt { panel.scriptText() }
        if (replaced.contains("gamma") && !replaced.contains("alpha")) {
            out("acceptance: Replace All rewrote every match")
        } else {
            problem("Replace All left the text as: ${replaced.replace("\n", "|")}")
        }
        onEdt { panel.hideFind() }

        onEdt { panel.editorView().select(0 until panel.scriptText().length) }
        onEdt { panel.commentAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "comment")) }
        val commented = onEdt { panel.scriptText() }
        if (commented.startsWith("// ")) {
            out("acceptance: Ctrl+/ commented the selected block")
        } else {
            problem("the block was not commented: ${commented.replace("\n", "|")}")
        }
        onEdt { panel.commentAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "comment")) }

        onEdt { panel.setScriptText("val spaced = 1   \n") }
        onEdt { panel.saveScript() }
        awaitIo("save trailing-whitespace document")
        val saved = onEdt { panel.scriptText() }
        if (saved == "val spaced = 1\n" && scratch.readText() == saved) {
            out("acceptance: saving stripped trailing whitespace from document and file")
        } else {
            problem("trailing whitespace survived the save: ${saved.replace("\n", "|")}")
        }

        // 11. Check（只编译，不执行）：S5 的最后一条断言（工单 13）
        //
        // The marker path is built inside the script from `java.io.tmpdir` instead of being
        // interpolated: a Windows path literal would need escaping that this harness would
        // then have to get right twice, and the test would silently check the wrong file.
        val marker = File(System.getProperty("java.io.tmpdir"), "ktsidle-acceptance-side-effect.txt")
        marker.delete()
        try {
            useScratch(
                """
                File(System.getProperty("java.io.tmpdir"), "ktsidle-acceptance-side-effect.txt").writeText("x")
                val acceptanceTyped: Int = "s"
                """.trimIndent()
            )
            checkAction("acceptance-check-side-effect")
            awaitConsole("check a document with a side effect")?.let { console ->
                expect("Check reported the type error", console, "—— 检查失败")
                expect("the Check diagnostic carried a position", console, "行 2, 列")
                if (marker.exists()) {
                    problem("Check executed the document: ${marker.name} was written to disk")
                } else {
                    out("acceptance: Check compiled without running the document")
                }
            }
        } finally {
            marker.delete()
        }

        // Check 的另外两条约束：通过时必须说话，且不得动会话；之后 Run 照常（工单 13）
        useScratch("""val acceptanceChecked = 7; println("checked-seed")""")
        runAction("acceptance-check-seed")
        awaitConsole("seed the session for the check")?.let {
            expectOutput("seeded the session before the check", it, "checked-seed")
        }

        checkAction("acceptance-check-clean")
        awaitConsole("check a compilable document")?.let { console ->
            expect("a compilable document checks out", console, "—— 检查通过")
        }

        onEdt { panel.submitRepl("acceptanceChecked") }
        awaitConsole("read the variable the check must not have dropped")?.let { console ->
            expect("Check left the session variables alone", console, "=> 7")
        }

        runAction("acceptance-after-check")
        awaitConsole("run after a check")?.let { console ->
            expectOutput("the document still runs after a check", console, "checked-seed")
        }

        // 12. 状态栏与入口（S8，工单 11）
        useScratch("val acceptanceOne = 1\nval acceptanceTwo = 2\nval acceptanceThree = 3\n")
        onEdt { panel.editorView().placeCaret(3, 5) }
        val position = onEdt { panel.positionText() }
        if (position == "Ln 3, Col 5") {
            out("acceptance: the status bar tracked the caret (Ln 3, Col 5)")
        } else {
            problem("the status bar says '$position' instead of 'Ln 3, Col 5'")
        }

        val fontSizeBefore = onEdt { panel.editorView().fontSize }
        val consoleBefore = onEdt { panel.consoleFontSize() }
        onEdt { panel.editorView().dispatchWheel(rotation = -1, control = true) }
        val fontSizeAfter = onEdt { panel.editorView().fontSize }
        if (fontSizeAfter > fontSizeBefore) {
            out("acceptance: Ctrl+wheel enlarged the text to $fontSizeAfter pt")
        } else {
            problem("Ctrl+wheel left the font at $fontSizeBefore pt")
        }

        // ADR-0043: the zoom is the window's, not the editor instance's.
        val consoleAfter = onEdt { panel.consoleFontSize() }
        if (consoleAfter > consoleBefore) {
            out("acceptance: the console followed the zoom to $consoleAfter pt")
        } else {
            problem("the console stayed at $consoleBefore pt while the editor grew to $fontSizeAfter pt")
        }

        val missingItems = listOf("剪切", "复制", "粘贴", "转到行…")
            .filterNot { label -> onEdt { panel.editorView().hasContextMenuItem(label) } }
        if (missingItems.isEmpty()) {
            out("acceptance: the editor context menu offers cut/copy/paste/go to line")
        } else {
            problem("the editor context menu is missing $missingItems")
        }

        panel.linePrompt = { "2" }
        onEdt { panel.editorView().clickContextMenuItem("转到行…") }
        val jumpedTo = onEdt { panel.editorView().selectionLine() }
        if (jumpedTo == 2) {
            out("acceptance: Go to Line in the context menu moved the editor")
        } else {
            problem("the context menu's Go to Line landed on line $jumpedTo")
        }

        // The browser seam is replaced on purpose: the acceptance must prove the menu is
        // wired, not that this machine happens to have a default browser configured.
        var openedDocs: java.net.URI? = null
        panel.openBrowser = { openedDocs = it }
        onEdt { panel.openKotlinDocs() }
        if (openedDocs != null) {
            out("acceptance: Help opened the Kotlin documentation")
        } else {
            problem("Help → Kotlin Docs did not hand a URI to the browser")
        }

        // 12. 无名文档直接运行（ADR-0032，工单 27）：F5 不再先弹另存为
        onEdt { panel.newScript() }
        onEdt { panel.setScriptText("println(args.size)\nprintln(__FILE__)") }
        onEdt {
            panel.runAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "untitled-run"))
        }
        awaitConsole("an untitled run")?.let { console ->
            expectOutput("an untitled document ran without Save As", console, "0\n")
            expect("the run used the scratch file as __FILE__", console, ".kts-idle")
        }

        // 13. 无名文档只能有一个（ADR-0033）：有内容又不命名，就开不出第二个
        onEdt { panel.setScriptText("val only = 1") }
        panel.chooseSaveTarget = { null }
        val tabsBeforeNew = onEdt { panel.tabCount() }
        onEdt {
            panel.newTabAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "new-doc"))
        }
        val tabsAfterNew = onEdt { panel.tabCount() }
        if (tabsAfterNew == tabsBeforeNew) {
            out("acceptance: New on a nameless document with work asked for a name")
        } else {
            problem("New added a tab despite an unnamed document holding work: $tabsBeforeNew -> $tabsAfterNew")
        }

        // 14. 设置对话框（A6，工单 06）：改一项、关闭、落盘
        //
        // The dialog itself is answered by a stub for the same reason the browser is: what
        // has to be proven is the wiring from "the user chose 2" to the next Enter and to the
        // store, not that this machine can show a modal window. `store` is the panel's own
        // store, so reading it back is the persistence check.
        panel.editSettings = { current -> current.copy(indentWidth = 2, trimOnSave = false) }
        onEdt { panel.openSettings() }
        onEdt {
            panel.setScriptText("fun main() {")
            panel.editorView().moveCaretTo(panel.scriptText().length)
            panel.editorView().pressKeyCode(KeyEvent.VK_ENTER)
        }
        val indented = onEdt { panel.scriptText() }
        if (indented == "fun main() {\n  ") {
            out("acceptance: the settings dialog set the indent width to 2")
        } else {
            problem("Enter after choosing width 2 produced '${indented.replace("\n", "|")}'")
        }

        val reread = EditorPreferences(store)
        if (reread.indentWidth == 2 && !reread.trimOnSave) {
            out("acceptance: the dialog's answers reached the settings store")
        } else {
            problem("the store reads back width ${reread.indentWidth} and trim ${reread.trimOnSave}")
        }

        // 15. 运行中就能看到输出（B1，ADR-0046）
        //
        // The assertion has to be made *while the script runs*: a console that only shows
        // output after the request ends would pass a "does it contain the line" check just
        // as happily. The second line is two seconds away, so at the moment the first one
        // appears the run must still be busy and the second line must not be there.
        useScratch("""println("stream-first"); Thread.sleep(2_000); println("stream-second")""")
        runAction("acceptance-streaming")
        var consoleAtFirstLine: String? = null
        val streamDeadline = System.currentTimeMillis() + 60_000
        while (consoleAtFirstLine == null && System.currentTimeMillis() < streamDeadline) {
            val shown = onEdt { panel.consoleText() }
            if (shown.contains("stream-first")) consoleAtFirstLine = shown
            else Thread.sleep(25)
        }
        val atFirst = consoleAtFirstLine
        if (atFirst == null) {
            problem("the first line of a streaming run never appeared")
        } else {
            if (onEdt { panel.isBusy }) {
                out("acceptance: output appeared while the script was still running")
            } else {
                problem("the first line only appeared after the run had finished")
            }
            if ("stream-second" in atFirst) {
                problem("both lines appeared at once, so the console waited for the end of the run")
            } else {
                out("acceptance: the second line had not been produced yet")
            }
            awaitConsole("streaming run")?.let { console ->
                expectOutput("the run finished and both lines are there", console, "stream-second")
            }
        }

        // 16. 脚本能问，界面能答（B2，ADR-0046 §5）
        //
        // The same proof shape as step 15: the answer only means something if the console had
        // said nothing before it. `readLine()` blocks, so the moment to check is while the
        // window is offering a place to answer — a run that printed its greeting first would
        // pass a "does the console contain it" check just as happily.
        useScratch("""println("stdin-ask"); val name = readLine(); println("stdin-hello " + name)""")
        runAction("acceptance-stdin")
        var consoleAtAsk: String? = null
        val askDeadline = System.currentTimeMillis() + 60_000
        while (consoleAtAsk == null && System.currentTimeMillis() < askDeadline) {
            if (onEdt { panel.isAwaitingInput() }) consoleAtAsk = onEdt { panel.consoleText() }
            else Thread.sleep(25)
        }
        val atAsk = consoleAtAsk
        if (atAsk == null) {
            problem("the script never asked for input")
        } else {
            if (onEdt { panel.isBusy }) {
                out("acceptance: the script is waiting for an answer")
            } else {
                problem("the run was over before it could be answered")
            }
            if ("stdin-hello" in atAsk) {
                problem("the script printed its greeting before it was given a name")
            } else {
                out("acceptance: nothing was printed before the answer")
            }
            onEdt { panel.submitRepl("ada") }
            awaitConsole("stdin run")?.let { console ->
                expectOutput("the answer reached the script", console, "stdin-hello ada")
            }
        }

        // 17. 长输出折叠（B3，ADR-0046 §6）
        //
        // The claim is not "the console is short" but "the console is short *and* nothing was
        // thrown away": the hint is checked, a middle line is checked to be absent, and the
        // same console is then expanded back to the full 200 lines.
        useScratch("""for (i in 1..200) println("fold-line" + i)""")
        runAction("acceptance-folding")
        awaitConsole("folding run")?.let { console ->
            // The console is shared by every step, so the count has to be this run's own
            // block: after its header, and before anything later.
            val block = console.substring(console.lastIndexOf(RUN_HEADER).coerceAtLeast(0))
            val visible = block.count { it == '\n' }
            if (visible <= ConsoleBuffer.FOLD_AFTER + 3) {
                out("acceptance: 200 lines were shown as $visible lines")
            } else {
                problem("200 lines were shown as $visible lines, so nothing folded")
            }
            if ("fold-line200" in block) {
                out("acceptance: the end of the output is still visible")
            } else {
                problem("the last line of the run is missing from the console")
            }
            if ("fold-line100" in block) {
                problem("a line from the middle is on screen, so the region did not fold")
            } else {
                out("acceptance: the middle of the output is folded away")
            }

            // The newest hint is this run's; earlier steps printed too few lines to fold.
            val hint = console.lastIndexOf(FOLD_HINT)
            if (hint < 0) {
                problem("no fold hint was written")
            } else if (!onEdt { panel.consoleView().toggleFoldAt(hint) }) {
                problem("the fold hint did not take a click")
            } else {
                val expanded = onEdt { panel.consoleText() }
                val block = expanded.substring(expanded.lastIndexOf(RUN_HEADER).coerceAtLeast(0))
                val lines = block.count { it == '\n' }
                if (lines >= 200) {
                    out("acceptance: expanding the hint restored $lines lines")
                } else {
                    problem("expanding the hint only brought back $lines lines")
                }
            }
        }
    }

    /** The separator `RunBlocks` writes before a run; the fold step measures from it. */
    private const val RUN_HEADER = "—— 运行"

    /** The folded middle's stand-in, as `ConsoleBuffer` writes it. */
    private const val FOLD_HINT = "已折叠"

    /** Waits until the session reports it can accept work again. */
    private fun awaitState(panel: KtsIdlePanel, timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (onEdt { panel.sessionState() } == SessionState.Ready) return true
            Thread.sleep(25)
        }
        return false
    }

    /** Identity of a cached file: same path, same size, same modification time. */
    private fun stamp(file: Path): String {
        val attributes = Files.readAttributes(file, BasicFileAttributes::class.java)
        return "${attributes.size()}@${attributes.lastModifiedTime()}"
    }

    /** Shows the window for a moment and captures it, so the acceptance leaves a picture. */
    private fun capture(
        frame: IdleFrame?,
        target: File,
        out: (String) -> Unit,
        problem: (String) -> Unit
    ) {
        if (frame == null) return
        try {
            target.parentFile?.mkdirs()
            // Robot captures whatever is on screen, so the window has to be on top of it.
            onEdt {
                frame.toFront()
                frame.requestFocus()
            }
            Thread.sleep(800) // give Swing time to paint the console before capturing
            val bounds = onEdt { frame.bounds }
            val image = Robot().createScreenCapture(bounds)
            ImageIO.write(image, "png", target)
            out("acceptance: screenshot ${target.path}")
        } catch (failure: Exception) {
            problem("screenshot failed: ${failure.message}")
        }
    }

    /** `<T>` result of a block on the event thread; exceptions surface to the caller. */
    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: Result<T>? = null
        SwingUtilities.invokeAndWait { outcome = runCatching(block) }
        return outcome!!.getOrThrow()
    }

    /** Last chunk of the console, ASCII only — it may be printed to an OEM code page. */
    private fun tail(console: String): String {
        val text = console.takeLast(1200).map { if (it.code in 0x20..0x7E || it == '\n') it else '?' }.joinToString("")
        return if (text.isBlank()) "" else "; console tail:\n$text"
    }
}

/** The coordinate a script asks for, so the acceptance does not keep a second copy of it. */
internal fun declaredCoordinate(source: String): String? =
    Regex("@file:DependsOn\\s*\\(\\s*\"([^\"]+)\"").find(source)?.groupValues?.get(1)

