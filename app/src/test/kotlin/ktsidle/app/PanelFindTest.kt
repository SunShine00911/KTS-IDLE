package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.event.ActionEvent
import java.io.File

/**
 * The find bar and its three homes: the editor, the console, and the multi-line selection.
 * `FindController` owns the state; these check what it shows and where the caret lands.
 */
class PanelFindTest : PanelFixture() {

    // ---- the bar searches the editor --------------------------------------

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

    // ---- ADR-0073: F3 re-anchors on the caret once the match is no longer selected ----

    @Test
    fun `f3 after clicking elsewhere starts after the new caret, not after the old match`() {
        val panel = panelWithText("foo a\nfoo b\nfoo c\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals(1, panel.editorView().selectionLine())

        onEdt { panel.editorView().placeCaret("foo a\nfoo b\n".length) } // start of the third line
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))

        assertEquals(3, panel.editorView().selectionLine(), "the third match, not the one after the stale index")
        assertEquals("3/3", panel.findBarView().counterText())
    }

    @Test
    fun `shift-f3 after clicking elsewhere starts before the new caret`() {
        val panel = panelWithText("foo a\nfoo b\nfoo c\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals(1, panel.editorView().selectionLine())

        onEdt { panel.editorView().placeCaret("foo a\nfoo b\n".length) }
        panel.findPreviousAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "p"))

        assertEquals(2, panel.editorView().selectionLine(), "the second match, directly above the new caret")
    }

    @Test
    fun `f3 after selecting text that is not the current match re-anchors on the caret`() {
        val panel = panelWithText("foo one foo two foo three\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        repeat(3) { panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n")) }
        assertEquals("3/3", panel.findBarView().counterText())

        onEdt { panel.editorView().select(4..6) } // "one", before the first match's successor
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))

        assertEquals("2/3", panel.findBarView().counterText(), "the next match after the selection, not a wrap from match 3")
    }

    @Test
    fun `consecutive shift-f3 keeps walking while the match stays selected`() {
        val panel = panelWithText("foo a\nfoo b\nfoo c\n")
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("foo")
        onEdt { panel.editorView().placeCaret("foo a\nfoo b\nfoo c\n".length) }

        panel.findPreviousAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "p"))
        assertEquals(3, panel.editorView().selectionLine(), "the first press anchors on the caret")
        panel.findPreviousAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "p"))

        assertEquals(2, panel.editorView().selectionLine(), "the selection still counts as the current match")
        assertEquals("2/3", panel.findBarView().counterText())
    }

    @Test
    fun `replace after the selection moved jumps to the next match instead of replacing the stale one`() {
        val panel = panelWithText("foo bar\nfoo baz\n")
        panel.showFind(replacing = true)
        panel.findBarView().setQuery("foo")
        panel.findBarView().setReplacement("qux")
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals(1, panel.editorView().selectionLine())

        onEdt { panel.editorView().placeCaret(4) } // just after the first "foo", nothing selected
        panel.findBarView().onReplace()

        assertEquals("foo bar\nfoo baz\n", panel.scriptText(), "the stale index must not be replaced")
        assertEquals(2, panel.editorView().selectionLine(), "replace first jumps to the next match")
        assertEquals("2/2", panel.findBarView().counterText())
    }

    @Test
    fun `replace one rewrites the current match and undoes in one step`() {
        val panel = panelWithText("foo bar\n")
        panel.showFind(replacing = true)
        panel.findBarView().setQuery("foo")
        panel.findBarView().setReplacement("qux")
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))

        panel.findBarView().let { bar -> bar.onReplace() }

        assertEquals("qux bar\n", panel.scriptText())

        panel.editorView().undo()
        assertEquals("foo bar\n", panel.scriptText(), "one undo must take the single replacement back")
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

    // ---- the bar looks where the keyboard is ------------------------------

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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.consoleHasFocus = { true }

        panel.showFind(replacing = true)

        assertFalse(panel.findBarView().isReplacing(), "the console is read-only; there is nowhere to replace into")
        assertEquals("控制台只读，没有替换", panel.statusText(), "the status line says why, without a dialog")
    }

    @Test
    fun `shift-f3 walks the console matches backwards`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
    fun `f3 in the console follows the caret after it moves`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        panel.consoleHasFocus = { true }
        onEdt { panel.consoleView().appendOutput("hit 1\nhit 2\nhit 3\n") }
        panel.showFind(replacing = false)
        panel.findBarView().setQuery("hit")
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))
        assertEquals("1/3", panel.findBarView().counterText())

        onEdt { panel.consoleView().find.pane.caretPosition = "hit 1\nhit 2\n".length }
        panel.findNextAction.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, "n"))

        assertEquals("3/3", panel.findBarView().counterText(), "the console's own caret decides where F3 resumes")
    }

    @Test
    fun `ctrl-f3 uses what is selected in the console`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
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

    // ---- go to line -------------------------------------------------------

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

    // ---- find the selection -----------------------------------------------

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

    // ---- find in files ----------------------------------------------------

    @Test
    fun `alt-f3 seeds the search with the document's directory, pattern and word`() {
        val file = File(dir, "seed.kts").apply { writeText("val greeting = 1") }
        val panel = KtsIdlePanel(
            session(), direct, searchPreferences = SearchPreferences(MemorySettings())
        , documentIo = DocumentIo(direct))
        onEdt { panel.loadScript(file) }
        var seen: FindInFilesWindow.FindInFilesRequest? = null
        panel.displayFindInFiles = { seen = it }

        onEdt { panel.openFindInFiles() }

        val request = seen ?: error("the dialog was never asked to open")
        assertEquals(dir.absolutePath, request.directory.absolutePath)
        assertEquals("*.kts", request.glob)
        assertEquals("val", request.query, "the word under the caret should seed the query")
        assertFalse(request.recurse, "the subdirectory box starts off, as in IDLE")
    }

    /** Ticket v8-02: the box the user ticked last time is what the next dialog opens with. */
    @Test
    fun `a ticked recurse box comes back ticked`() {
        val store = MemorySettings()
        SearchPreferences(store).recurse = true
        val panel = KtsIdlePanel(
            session(), direct, searchPreferences = SearchPreferences(store)
        , documentIo = DocumentIo(direct))
        var seen: FindInFilesWindow.FindInFilesRequest? = null
        panel.displayFindInFiles = { seen = it }

        onEdt { panel.openFindInFiles() }

        assertTrue(seen!!.recurse, "the dialog forgot a choice the user had already made")
    }

    @Test
    fun `the last searched directory wins over the document's own`() {
        val elsewhere = File(dir, "lib").apply { mkdirs() }
        val store = MemorySettings()
        SearchPreferences(store).directory = elsewhere
        val file = File(dir, "seed.kts").apply { writeText("val a = 1") }
        val panel = KtsIdlePanel(
            session(), direct, searchPreferences = SearchPreferences(store)
        , documentIo = DocumentIo(direct))
        onEdt { panel.loadScript(file) }
        var seen: FindInFilesWindow.FindInFilesRequest? = null
        panel.displayFindInFiles = { seen = it }

        onEdt { panel.openFindInFiles() }

        assertEquals(elsewhere.absolutePath, seen!!.directory.absolutePath)
    }

    @Test
    fun `a hit opens the file it names and puts the caret on the line`() {
        val target = File(dir, "hit.kts").apply { writeText("one\ntwo") }
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        onEdt { panel.openHit(FileHit(target, 2, 2, "two")) }

        assertEquals("one\ntwo", panel.scriptText())
        assertTrue(panel.positionText().startsWith("行 2"), panel.positionText())
    }
}
