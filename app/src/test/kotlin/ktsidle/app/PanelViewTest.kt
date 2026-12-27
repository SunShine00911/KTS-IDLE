package ktsidle.app

import ktsidle.app.ui.TextBold
import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.io.File
import java.util.concurrent.Executor

/**
 * How the window shows a document: the status bar under the caret, zoom (ADR-0043), the
 * completion list and the call tip, the line-number column, the block-context strip, and
 * the settings dialog that governs them.
 */
class PanelViewTest : PanelFixture() {

    // ---- the status bar follows the caret ---------------------------------

    /** S8 asks for the 1-based line and column; the Chinese catalog reads `行 12, 列 5`. */
    @Test
    fun `the status bar follows the caret`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        onEdt { panel.currentTab().editor.placeCaret(1, 1) }
        assertEquals("行 1, 列 1", panel.positionText())

        onEdt { panel.setScriptText("val a = 1\nval bb = 2\n") }
        onEdt { panel.currentTab().editor.placeCaret(2, 5) }
        assertEquals("行 2, 列 5", panel.positionText())
    }

    /** Each tab owns its caret, so the number has to belong to the tab in front. */
    @Test
    fun `switching tabs shows the position of the tab that came forward`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        // A file-backed first tab: since ADR-0033 a second document needs the first to have
        // a name, and this test is about carets, not about naming.
        withFile(panel)
        onEdt { panel.setScriptText("val first = 1\nval second = 2\n") }
        onEdt { panel.currentTab().editor.placeCaret(2, 4) }

        onEdt { panel.newScript() }
        onEdt { panel.setScriptText("val fresh = 1\n") }
        onEdt { panel.currentTab().editor.placeCaret(1, 3) }
        assertEquals("行 1, 列 3", panel.positionText())

        onEdt { panel.selectTab(0) }

        assertEquals("行 2, 列 4", panel.positionText(), "the first tab kept its own caret")
    }

    // ---- zoom -------------------------------------------------------------

    /**
     * ADR-0043: the zoom was per-editor, so a new tab silently went back to 14 pt while the
     * one the user had adjusted stayed big.
     */
    @Test
    fun `a new tab opens at the size the window was left at`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)

        onEdt { panel.zoomBy(2) }
        val zoomed = panel.editorView().fontSize
        onEdt { panel.newScript() }

        assertEquals(zoomed, panel.editorView().fontSize, "the new tab fell back to the default size")
        assertEquals(16, zoomed)
    }

    @Test
    fun `zooming one tab resizes every other tab`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)
        onEdt { panel.newScript() }

        onEdt { panel.selectTab(0) }
        onEdt { panel.zoomBy(3) }
        onEdt { panel.selectTab(1) }

        assertEquals(17, panel.editorView().fontSize, "the tab in the background kept the old size")
    }

    @Test
    fun `the console follows the zoom and stays one point under the text`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        assertEquals(13, panel.consoleFontSize(), "the console used to be a fixed 13 pt")

        onEdt { panel.zoomBy(2) }

        assertEquals(15, panel.consoleFontSize())
        assertEquals(panel.editorView().fontSize - 1, panel.consoleFontSize())
    }

    @Test
    fun `zooming says the size and reset puts it back`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        onEdt { panel.zoomBy(1) }
        assertEquals("字号 15 pt", panel.statusText())

        onEdt { panel.resetFontSize() }
        assertEquals("字号 14 pt", panel.statusText())
        assertEquals(14, panel.editorView().fontSize)
    }

    @Test
    fun `a stored size is applied to the tab and the console it opens with`() {
        val stored = TextSize(MemorySettings(mapOf(TextSize.KEY to "18")))
        val panel = KtsIdlePanel(session(), direct, textSize = stored, documentIo = DocumentIo(direct))

        assertEquals(18, panel.editorView().fontSize)
        assertEquals(17, panel.consoleFontSize())
    }

    // ---- the body font face (v8-03) ---------------------------------------

    /**
     * Ticket v8-03: the face is a window value, so one answer from the dialog has to reach the
     * same three surfaces the size reaches — and it must not drag the size with it.
     */
    @Test
    fun `changing the face reaches the editor, the console and the shell`() {
        val face = TextFace(available = { setOf(java.awt.Font.MONOSPACED, "Serif") })
        val panel = KtsIdlePanel(session(), direct, textFace = face, documentIo = DocumentIo(direct))

        onEdt { panel.applySettings(EditorSettings(fontFamily = "Serif")) }

        assertEquals("Serif", panel.editorView().fontFamily())
        assertEquals("Serif", panel.consoleFontFamily())
        assertEquals("Serif", panel.replFontFamily())
        assertEquals(14, panel.editorView().fontSize, "a new face must not resize the text")
    }

    // ---- body text weight (ADR-0073) ---------------------------------------

    @Test
    fun `body text is regular by default`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        assertFalse(panel.editorView().fontBold())
        assertFalse(panel.consoleView().fontBold())
        assertFalse(panel.replFontBold())
    }

    @Test
    fun `changing bold reaches the editor, the console and the shell without resizing`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)

        onEdt { panel.applySettings(EditorSettings(fontBold = true)) }

        assertTrue(panel.editorView().fontBold())
        assertTrue(panel.consoleView().fontBold())
        assertTrue(panel.replFontBold())
        assertEquals(14, panel.editorView().fontSize, "bold must not resize the text")
        assertEquals(13, panel.consoleFontSize())
    }

    @Test
    fun `a tab opened later opens bold and turning it off restores plain text`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel)
        onEdt { panel.applySettings(EditorSettings(fontBold = true)) }

        onEdt { panel.newScript() }
        assertTrue(panel.editorView().fontBold(), "a new tab inherits the window's weight")

        onEdt { panel.applySettings(EditorSettings(fontBold = false)) }

        assertFalse(panel.editorView().fontBold())
        assertFalse(panel.consoleView().fontBold())
        assertFalse(panel.replFontBold())
    }

    @Test
    fun `a stored bold is applied to the tab and the console it opens with`() {
        val stored = TextBold(MemorySettings(mapOf(TextBold.KEY to "true")))
        val panel = KtsIdlePanel(session(), direct, textBold = stored, documentIo = DocumentIo(direct))

        assertTrue(panel.editorView().fontBold())
        assertTrue(panel.consoleView().fontBold())
        assertTrue(panel.replFontBold())
    }

    @Test
    fun `the dialog shows the bold setting in force`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        onEdt { panel.applySettings(EditorSettings(fontBold = true)) }
        var seen: EditorSettings? = null
        panel.editSettings = { current ->
            seen = current
            null
        }

        onEdt { panel.openSettings() }

        assertEquals(true, seen?.fontBold)
    }

    @Test
    fun `a stored face is applied to the tab and the console it opens with`() {
        val stored = TextFace(
            MemorySettings(mapOf(TextFace.KEY to "Serif")),
            available = { setOf(java.awt.Font.MONOSPACED, "Serif") }
        )
        val panel = KtsIdlePanel(session(), direct, textFace = stored, documentIo = DocumentIo(direct))

        assertEquals("Serif", panel.editorView().fontFamily())
        assertEquals("Serif", panel.consoleFontFamily())
    }

    // ---- the completion list and the call tip -----------------------------

    /**
     * Ticket v6-02 end to end: the action asks the session, the popup appears, Enter replaces
     * the prefix. The `JWindow` is skipped headless; what matters is the text it leaves behind.
     */
    @Test
    fun `Ctrl+Space then Enter inserts the chosen completion`() {
        val fake = session().apply { completionNames = listOf("greeting") }
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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

    /**
     * Ticket v10-02, the half of ki's `topLevelCallablesAndKeywords` we can keep: keywords
     * come from the lexer, stdlib top-level functions are not in the session namespace.
     *
     * `private` proves the real keyword table is consulted; `mutableListOf` proves no
     * reflection-based namespace can invent a top-level function name.
     */
    @Test
    fun `Ctrl+Space offers the lexer's keywords and no stdlib functions`() {
        val keywordsOnly = session().apply { completionNames = emptyList() }
        val panel = KtsIdlePanel(keywordsOnly, direct, documentIo = DocumentIo(direct))
        onEdt { panel.setScriptText("pri") }
        onEdt { panel.editorView().placeCaret(3) }

        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }

        assertEquals(listOf(""), keywordsOnly.completions, "the action asked the session")
        assertEquals(listOf("private"), panel.completionShown(), "keywords come from the lexer")

        val stdlibOnly = session().apply { completionNames = emptyList() }
        val other = KtsIdlePanel(stdlibOnly, direct, documentIo = DocumentIo(direct))
        onEdt { other.setScriptText("mutableL") }
        onEdt { other.editorView().placeCaret(8) }

        onEdt { other.completionAction.actionPerformed(ActionEvent(other, ActionEvent.ACTION_PERFORMED, "complete")) }

        assertEquals(listOf(""), stdlibOnly.completions, "the prefix was asked even though it cannot match")
        assertFalse(other.completionVisible(), "no keyword and no name means no popup")
    }

    @Test
    fun `Esc closes completions without editing the line`() {
        val fake = session().apply { completionNames = listOf("greeting") }
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        onEdt { panel.setScriptText("gre") }
        onEdt { panel.editorView().placeCaret(3) }
        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }

        onEdt { panel.editorView().pressKeyCode(KeyEvent.VK_ESCAPE) }

        assertEquals("gre", panel.scriptText())
        assertFalse(panel.completionVisible())
    }

    /**
     * Ticket v7-01 (decision (c) in v6-04): Tab commits the highlight while the list is open,
     * and is plain indentation again the moment the list closes. The second half is the
     * invariant v5-08 pinned — a Tab that silently stops indenting is worse than no Tab
     * completion at all.
     */
    @Test
    fun `Tab commits an open completion and indents again once it closes`() {
        val fake = session().apply { completionNames = listOf("greeting") }
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        onEdt { panel.setScriptText("gre") }
        onEdt { panel.editorView().placeCaret(3) }
        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }
        assertTrue(panel.completionVisible())

        onEdt { panel.editorView().pressKeyCode(KeyEvent.VK_TAB) }

        assertEquals("greeting", panel.scriptText())
        assertFalse(panel.completionVisible())

        onEdt { panel.editorView().pressKeyCode(KeyEvent.VK_TAB) }

        assertEquals("greeting    ", panel.scriptText(), "at a tab stop Tab still adds one whole unit")
    }

    /** Ticket v6-03: Ctrl+backslash paints the core's string; `)` closes it. */
    @Test
    fun `Ctrl+backslash shows and a closing parenthesis hides the call tip`() {
        val fake = session().apply { callTipAnswer = "fun greet(name: String)" }
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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

    @Test
    fun `a comma after an editor call tip asks for the signature again`() {
        val fake = session().apply { callTipAnswer = "fun greet(name: String, age: Int)" }
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
        onEdt { panel.setScriptText("greet(") }
        onEdt { panel.editorView().placeCaret(6) }
        onEdt { panel.callTipAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "tip")) }
        assertTrue(panel.callTipVisible())

        onEdt { panel.editorView().type(",") }
        drainEdt()

        assertEquals(listOf("greet", "greet"), fake.callTipRequests, "the comma must refresh, not silently stop")
        assertTrue(panel.callTipVisible())
    }

    /** The two popups sit on the same caret, so opening one has to close the other. */
    @Test
    fun `opening a call tip closes the completion list`() {
        val fake = session().apply {
            completionNames = listOf("greeting")
            callTipAnswer = "fun greet(name: String)"
        }
        val panel = KtsIdlePanel(fake, direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(fake, Executor { queued += it }, documentIo = DocumentIo(direct))
        onEdt { panel.setScriptText("gre") }
        onEdt { panel.editorView().placeCaret(3) }
        onEdt { panel.completionAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "complete")) }
        onEdt { panel.editorView().placeCaret(0) }
        queued.forEach { it.run() }
        drainEdt()

        assertFalse(panel.completionVisible(), "the list was asked for a caret that no longer exists")
    }

    // ---- editing the selection --------------------------------------------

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

    // ---- the whole document ------------------------------------------------

    /**
     * v8-01: IDLE's Format → Strip Trailing Whitespace. The save policy only trims line tails;
     * this one also folds the end of the file, which is why it is a command of its own.
     */
    @Test
    fun `strip trailing whitespace cleans the document in front and folds its end`() {
        val panel = panelWithText("val a = 1   \n\n\n")

        panel.rstripAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "rstrip"))

        assertEquals("val a = 1\n", panel.scriptText())
    }

    /** IDLE wraps the walk in `undo_block_start/stop`, so one Ctrl+Z is the whole file. */
    @Test
    fun `one undo puts every stripped line back`() {
        val panel = panelWithText("val a = 1   \nval b = 2\t\n\n\n")

        panel.rstripAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "rstrip"))
        assertEquals("val a = 1\nval b = 2\n", panel.scriptText())

        panel.currentTab().editor.undo()

        assertEquals("val a = 1   \nval b = 2\t\n\n\n", panel.scriptText(), "one step, not one per line")
    }

    /** A clean file must not gain the `*` marker just because the command ran. */
    @Test
    fun `a clean document is left alone and stays clean`() {
        val panel = panelWithText("val a = 1\n")
        assertFalse(panel.currentTab().isDirty)

        panel.rstripAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "rstrip"))

        assertEquals("val a = 1\n", panel.scriptText())
        assertFalse(panel.currentTab().isDirty, "the command reported a change it did not make")
    }

    // ---- the line-number column -------------------------------------------

    @Test
    fun `line numbers are on before anyone asks`() {
        assertTrue(KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct)).lineNumbersVisible())
    }

    @Test
    fun `turning line numbers off applies to every tab, not just the front one`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val first = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store), documentIo = DocumentIo(direct))
        first.setLineNumbers(false)

        val second = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store), documentIo = DocumentIo(direct))

        assertFalse(second.lineNumbersVisible(), "a new window ignored the stored preference")
    }

    // ---- a window with nothing to show ------------------------------------

    @Test
    fun `zoom height without a window is a no-op, not a crash`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        panel.toggleZoomHeight()

        assertEquals("", panel.scriptText())
    }

    // ---- the block-context strip ------------------------------------------

    @Test
    fun `the context strip is on before anyone asks`() {
        assertTrue(KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct)).codeContextVisible())
    }

    @Test
    fun `turning the context strip off applies to every tab and survives a restart`() {
        val store = MemorySettings()
        val panel = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store), documentIo = DocumentIo(direct))
        val file = File(dir, "first.kts").apply { writeText("val a = 1") }
        onEdt { panel.loadScript(file) }
        panel.newScript()

        panel.setCodeContext(false)

        assertFalse(panel.codeContextVisible())
        panel.selectTab(0)
        assertFalse(panel.codeContextVisible(), "the background tab kept its strip")
        val fresh = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store), documentIo = DocumentIo(direct))
        assertFalse(fresh.codeContextVisible())
    }

    // ---- the settings dialog ----------------------------------------------

    @Test
    fun `the dialog opens on the values in force`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store), documentIo = DocumentIo(direct))
        panel.editSettings = { null }

        onEdt { panel.openSettings() }

        assertEquals(4, panel.indentWidth())
        assertEquals(14, panel.editorView().fontSize)
        assertEquals(setOf<String>(), store.keys(), "a cancel must not touch the registry")
    }

    @Test
    fun `the dialog and the format menu share one trim setting`() {
        val store = MemorySettings()
        val panel = KtsIdlePanel(session(), direct, editorPreferences = EditorPreferences(store), documentIo = DocumentIo(direct))
        panel.editSettings = { current -> current.copy(trimOnSave = false) }

        onEdt { panel.openSettings() }

        assertFalse(panel.trimOnSave)
        assertFalse(EditorPreferences(store).trimOnSave, "the next window has to see the dialog's answer")
    }
}
