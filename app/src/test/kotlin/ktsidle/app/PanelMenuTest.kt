package ktsidle.app

import ktsidle.app.ui.actionFailed
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.HeadlessException
import java.awt.event.ActionEvent
import java.awt.print.PrinterException
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem

/**
 * The menu bar that does not touch the document: help, about, the word under the caret,
 * and printing (ADR-0032).
 */
class PanelMenuTest : PanelFixture() {

    // ---- help and about ---------------------------------------------------

    @Test
    fun `help opens the kotlin documentation`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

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
    fun `help is an offline document that carries the live shortcut list`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        var shown = 0
        panel.displayAbout = { shown++ }

        panel.openAbout()

        assertEquals(1, shown)
    }

    // ---- the word under the caret -----------------------------------------

    @Test
    fun `shift-f1 looks up the word under the caret`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val a = 42")
        panel.editorView().placeCaret(9)
        var opened = false
        panel.openBrowser = { opened = true }

        panel.contextHelp()

        assertEquals(false, opened)
    }

    @Test
    fun `a missing browser prints the address instead of failing silently`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("val greeting = 1")
        panel.editorView().placeCaret(8)
        panel.openBrowser = { throw UnsupportedOperationException("没有浏览器") }

        panel.contextHelp()
        drainEdt()

        assertTrue("无法打开浏览器" in panel.consoleText(), panel.consoleText())
        assertTrue("kotlinlang.org" in panel.consoleText(), panel.consoleText())
    }

    // ---- printing ---------------------------------------------------------

    @Test
    fun `ctrl-p hands the current document to the printer`() {
        val panel = panelWithText("println(1)\n")
        val printed = mutableListOf<PrintDocument>()
        panel.printer = { FakePrinter(into = printed) }
        panel.printRunner = { it() }

        onEdt { panel.printAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "print")) }

        assertEquals(1, printed.size, "the printer was asked once, or not at all")
        assertEquals("println(1)\n", printed[0].text)
        assertEquals("edit.kts", printed[0].title)
    }

    /** ADR-0073: bold is a screen surface; paper stays regular even when the editor is bold. */
    @Test
    fun `bold in the editor does not make the printed page bold`() {
        val panel = panelWithText("println(1)\n")
        onEdt { panel.applySettings(EditorSettings(fontBold = true)) }
        val printed = mutableListOf<PrintDocument>()
        panel.printer = { FakePrinter(into = printed) }
        panel.printRunner = { it() }

        onEdt { panel.printDocument() }

        assertTrue(printed.single().font.isPlain, "the printed page must stay regular")
    }

    /** ADR-0032: the buffer is in memory, so there is nothing to save before printing it. */
    @Test
    fun `an untitled document prints too and says it has no file`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.setScriptText("println(2)")
        val printed = mutableListOf<PrintDocument>()
        panel.printer = { FakePrinter(into = printed) }
        panel.printRunner = { it() }

        onEdt { panel.printDocument() }

        assertEquals(PrintLayout.UNTITLED, printed.single().title)
        assertEquals("println(2)", printed.single().text)
    }

    @Test
    fun `a cancelled print dialog prints nothing and says nothing`() {
        val panel = panelWithText("println(1)\n")
        val printed = mutableListOf<PrintDocument>()
        panel.printer = { FakePrinter(accept = false, into = printed) }
        panel.printRunner = { it() }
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
        panel.printRunner = { it() }
        var reported = ""
        panel.reportError = { reported = it }

        onEdt { panel.printDocument() }

        assertEquals("打印失败：no paper", reported)
    }

    @Test
    fun `a machine that cannot make a job at all is reported, not thrown`() {
        val panel = panelWithText("println(1)\n")
        panel.printer = { throw HeadlessException("no desktop") }
        panel.printRunner = { it() }
        var reported = ""
        panel.reportError = { reported = it }

        onEdt { panel.printDocument() }

        assertEquals("打印失败：no desktop", reported)
    }

    // ---- edit menu follows the keyboard (ADR-0063) ------------------------

    private fun editItem(panel: KtsIdlePanel, label: String): JMenuItem {
        val editMenu = (0 until panel.menuBar.menuCount)
            .map { panel.menuBar.getMenu(it) }
            .first { it.text == "编辑" }
        return (0 until editMenu.itemCount)
            .mapNotNull { editMenu.getItem(it) }
            .first { it.text == label }
    }

    private fun clickEdit(panel: KtsIdlePanel, label: String) = onEdt { editItem(panel, label).doClick() }

    private fun panelWithScript(text: String = "val keep = 1\n"): KtsIdlePanel =
        KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct)).apply { setScriptText(text) }

    private fun consoleFocus(panel: KtsIdlePanel) {
        panel.editFocusOwner = { panel.consoleView().find.pane }
    }

    @Test
    fun `edit copy in the console copies the folded selection and leaves the editor alone`() {
        val panel = panelWithScript()
        onEdt { panel.editorView().selectAll() }
        val editorBefore = panel.scriptText()
        val editorSelectionBefore = panel.editorView().selectedText()
        val written = mutableListOf<String>()
        panel.writeClipboard = { written += it }
        consoleFocus(panel)
        val console = panel.consoleView()
        val lines = (1..500).joinToString("") { "line$it\n" }
        onEdt { console.appendOutput(lines) }
        val shown = settle(console)
        assertTrue("已折叠" in shown, "the console is supposed to be folded here")
        onEdt { console.selectRange(0, shown.length) }

        clickEdit(panel, "复制")

        val copied = written.single()
        assertEquals(onEdt { console.fullText() }, copied)
        assertTrue("line250" in copied, "the folded middle must be in the copy")
        assertFalse("已折叠" in copied, "a hint is not output")
        assertEquals(editorBefore, panel.scriptText())
        assertEquals(editorSelectionBefore, panel.editorView().selectedText())
    }

    @Test
    fun `a console context-menu copy the clipboard refuses is said in the window`() {
        val panel = panelWithScript()
        val notices = mutableListOf<String>()
        panel.reportNotice = { notices += it }
        val console = panel.consoleView()
        onEdt { console.appendOutput("output\n") }
        settle(console)
        console.clipboardWriter = { throw IllegalStateException("clipboard busy") }

        assertTrue(onEdt { console.menu().click("复制全部（含折叠内容）") })

        assertEquals(1, notices.size, notices.toString())
        assertTrue("剪贴板" in notices.single(), notices.single())
    }

    @Test
    fun `edit copy in the console reports a clipboard that refuses the text`() {
        val panel = panelWithScript()
        val notices = mutableListOf<String>()
        panel.reportNotice = { notices += it }
        panel.writeClipboard = { throw IllegalStateException("clipboard busy") }
        consoleFocus(panel)
        val console = panel.consoleView()
        onEdt { console.appendOutput("output\n") }
        val shown = settle(console)
        onEdt { console.selectRange(0, shown.length) }

        clickEdit(panel, "复制")

        assertEquals(1, notices.size, notices.toString())
        assertTrue("剪贴板" in notices.single(), notices.single())
    }

    @Test
    fun `an editor clipboard failure is reported in the window`() {
        val panel = panelWithScript()
        val notices = mutableListOf<String>()
        panel.reportNotice = { notices += it }

        onEdt { panel.editorView().onClipboardFailed(IllegalStateException("clipboard busy")) }

        assertEquals(1, notices.size, notices.toString())
        assertTrue("剪贴板" in notices.single(), notices.single())
    }

    @Test
    fun `edit copy in the console without a selection writes nothing`() {        val panel = panelWithScript()
        onEdt { panel.editorView().selectAll() }
        val written = mutableListOf<String>()
        panel.writeClipboard = { written += it }
        consoleFocus(panel)
        onEdt { panel.consoleView().appendOutput("output\n") }
        settle(panel.consoleView())

        clickEdit(panel, "复制")

        assertTrue(written.isEmpty(), "an empty console selection is a no-op, not an editor copy")
        assertEquals("val keep = 1\n", panel.editorView().selectedText())
    }

    @Test
    fun `edit select all in the console selects the output, not the script`() {
        val panel = panelWithScript()
        consoleFocus(panel)
        val console = panel.consoleView()
        onEdt { console.appendOutput("hello\nworld\n") }
        settle(console)

        clickEdit(panel, "全选")

        val length = onEdt { console.text().length }
        assertEquals(0 until length, onEdt { console.selectionRange() })
        assertEquals("", panel.editorView().selectedText())
        assertEquals("val keep = 1\n", panel.scriptText())
    }

    @Test
    fun `cut paste undo and redo in the console do not touch the script`() {
        val panel = panelWithScript()
        onEdt { panel.editorView().selectAll() }
        val editorBefore = panel.scriptText()
        val editorSelectionBefore = panel.editorView().selectedText()
        consoleFocus(panel)
        val console = panel.consoleView()
        onEdt { console.appendOutput("output\n") }
        settle(console)

        clickEdit(panel, "剪切")
        clickEdit(panel, "粘贴")
        clickEdit(panel, "撤销")
        clickEdit(panel, "重做")

        assertEquals(editorBefore, panel.scriptText())
        assertEquals(editorSelectionBefore, panel.editorView().selectedText())
    }

    @Test
    fun `undo and redo with the console focused leave an undoable script edit in place`() {
        val panel = panelWithScript("abc")
        onEdt {
            panel.editorView().placeCaret(0)
            panel.editorView().type("x")
        }
        val typed = panel.scriptText()
        assertEquals("xabc", typed)
        consoleFocus(panel)
        onEdt { panel.consoleView().appendOutput("output\n") }
        settle(panel.consoleView())

        clickEdit(panel, "撤销")
        clickEdit(panel, "重做")

        assertEquals(typed, panel.scriptText())
    }

    @Test
    fun `edit verbs with the keyboard in the REPL act on the shell input`() {
        val panel = panelWithScript()
        val repl = panel.replInputArea()
        onEdt { repl.textComponent().document.insertString(0, "draft", null) }
        panel.editFocusOwner = { repl.textComponent() }

        clickEdit(panel, "撤销")
        assertEquals("", repl.inputText())
        clickEdit(panel, "重做")
        assertEquals("draft", repl.inputText())
        assertEquals("val keep = 1\n", panel.scriptText())
    }

    @Test
    fun `edit verbs with the keyboard in the find bar act on the find field`() {
        val panel = panelWithScript()
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        panel.editFocusOwner = { panel.findBarView().queryFieldView() }

        clickEdit(panel, "全选")

        assertEquals("foo", panel.findBarView().queryFieldView().selectedText)
        assertEquals("", panel.editorView().selectedText())
    }

    @Test
    fun `edit verbs with the keyboard in the editor or nowhere else still act on the editor`() {
        val panel = panelWithScript()
        panel.editFocusOwner = { panel.editorView().textComponent() }

        clickEdit(panel, "全选")

        assertEquals("val keep = 1\n", panel.editorView().selectedText())

        panel.editFocusOwner = { null }
        onEdt { panel.editorView().placeCaret(0) }
        clickEdit(panel, "全选")

        assertEquals("val keep = 1\n", panel.editorView().selectedText())
    }

    @Test
    fun `a failing view checkbox is reported under its label`() {
        val failures = mutableListOf<Pair<String, Throwable>>()
        val previous = actionFailed
        actionFailed = { name, error -> failures += name to error }
        try {
            val refusing = object : Settings by MemorySettings() {
                override fun put(key: String, value: String) = error("prefs are read-only")
            }
            val panel = KtsIdlePanel(
                session(),
                direct,
                editorPreferences = EditorPreferences(refusing),
                documentIo = DocumentIo(direct)
            )
            val item = menuItemNamed(panel.menuBar, "显示行号")
            assertNotNull(item, "the view menu must hold the line-number checkbox")

            onEdt { item!!.doClick() }
        } finally {
            actionFailed = previous
        }

        assertEquals(listOf("显示行号"), failures.map { it.first }, failures.toString())
    }
}

private fun menuItemNamed(menuBar: JMenuBar, text: String): JMenuItem? {
    fun search(menu: JMenu): JMenuItem? {
        for (index in 0 until menu.menuComponentCount) {
            val component = menu.getMenuComponent(index)
            if (component is JMenu) search(component)?.let { return it }
            if (component is JMenuItem && component.text == text) return component
        }
        return null
    }
    for (index in 0 until menuBar.menuCount) search(menuBar.getMenu(index))?.let { return it }
    return null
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
