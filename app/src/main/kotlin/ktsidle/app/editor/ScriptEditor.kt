package ktsidle.app.editor

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.JTextPane
import javax.swing.KeyStroke
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.UndoableEditListener
import javax.swing.text.AbstractDocument
import javax.swing.text.BadLocationException
import javax.swing.text.DefaultEditorKit
import javax.swing.text.DefaultHighlighter
import javax.swing.text.Document
import javax.swing.text.Element
import javax.swing.text.JTextComponent
import javax.swing.text.StyleConstants
import javax.swing.undo.AbstractUndoableEdit
import javax.swing.undo.UndoManager
import javax.swing.undo.UndoableEdit
import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import ktsidle.app.ui.Palette
import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import ktsidle.app.ui.guardClipboardActions
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.Log

/**
 * The script editor pane: syntax highlighting, auto-indent, line numbers and undo.
 * Deliberately dumb about files and execution — those live in the panel and the run
 * controller (ADR-0007).
 *
 * The font size is not the editor's own: [textSize] is shared with the console, the REPL
 * input and every other tab, so a zoom is a window-wide setting rather than a property of
 * whichever editor happened to have the focus (ADR-0043). [textFace] is shared the same way
 * and for the same reason: a family chosen once is the window's (v8-03).
 */
class ScriptEditor(
    private val textSize: TextSize = TextSize(),
    private val textFace: TextFace = TextFace(),
    private val labels: AppText = UiText.current
) : JPanel(BorderLayout()) {

    private val textPane = object : JTextPane() {
        // Never wrap (a script line is a line), but fill the viewport so the whole
        // editor surface is clickable and looks like one sheet of paper.
        override fun getScrollableTracksViewportWidth(): Boolean = false

        override fun getPreferredSize(): Dimension {
            val preferred = super.getPreferredSize()
            val viewportWidth = parent?.width ?: 0
            if (preferred.width < viewportWidth) preferred.width = viewportWidth
            return preferred
        }
    }.apply {
        font = Font(textFace.family, Font.PLAIN, textSize.size)
        background = Palette.SURFACE_EDITOR
        caretColor = Palette.INK
        border = BorderFactory.createEmptyBorder(6, 6, 6, 6)
        // ADR-0056: the text is already readable through AccessibleText; the name is what
        // lets a screen reader and a UI test point at this editor among several widgets.
        accessibleContext.accessibleName = labels["editor.name"]
    }

    private val scrollPane = JScrollPane(textPane)
    private val gutter = LineNumberGutter(textPane)

    /** Reads the visible band and scrolls by lines; `center-insert` is its only caller so far. */
    private val viewportScroll = ViewportScroll(scrollPane.viewport, textPane)
    /**
     * Ticket 02: the enclosing block headers, pinned above the text. Read-only and never focused:
     * it is a hint, not a place to type.
     */
    private val contextStrip = JTextArea().apply {
        isEditable = false
        isFocusable = false
        lineWrap = false
        isOpaque = true
        background = Palette.SURFACE_CONTEXT
        foreground = Palette.MUTED
        font = Font(textFace.family, Font.PLAIN, textSize.secondary)
        border = BorderFactory.createEmptyBorder(2, 6, 2, 6)
        isVisible = false
        accessibleContext.accessibleName = labels["editor.contextName"]
    }
    private val highlighter = KotlinHighlighter()
    private val undoManager = UndoManager()
    private val undoListener = UndoableEditListener { recordEdit(it.edit) }
    private val highlightTimer = Timer(HIGHLIGHT_DELAY_MS) { highlight() }

    /**
     * Unsubscribes for the shared size/face listeners. Kept so a closed tab's editor is not
     * retained (and still resized) by the window's shared values after its tab is gone.
     */
    private val unsubscribers = mutableListOf<() -> Unit>()

    /**
     * The run of single characters the user is currently typing (ticket 36). Swing records one
     * edit per keystroke, so without this `Ctrl+Z` walks back a character at a time; merging
     * consecutive characters of the same class makes one press undo one word.
     */
    private var typingRun: TypingRun? = null

    /** Background of a line a diagnostic points at, and of the line revealed by a click. */
    private val errorPainter = DefaultHighlighter.DefaultHighlightPainter(Palette.ERROR_RANGE)
    private val revealPainter = DefaultHighlighter.DefaultHighlightPainter(Palette.REVEAL_RANGE)

    /** Every match of the current search (ticket 05); separate from error marks. */
    private val matchPainter = DefaultHighlighter.DefaultHighlightPainter(Palette.MATCH)
    private val matchMarks = mutableListOf<Mark>()

    /**
     * The bracket pair next to the caret (ticket 44). A colour of its own so it cannot be
     * confused with a search hit (yellow) or a diagnostic (pink).
     */
    private val bracketPainter = DefaultHighlighter.DefaultHighlightPainter(Palette.BRACKET_RANGE)
    private val bracketMarks = mutableListOf<Mark>()

    /** State of the Alt+/ cycle (ticket 45); null between runs. */
    private var expandCycle: WordExpander.Cycle? = null

    /**
     * Highlighter marks, never document edits: the undo history stays untouched. The range is
     * remembered next to the tag because Swing's [javax.swing.text.Highlighter] hands offsets
     * out per mark, not per tag.
     */
    private val errorMarks = mutableListOf<Mark>()
    private var revealMark: Mark? = null

    private data class Mark(val tag: Any, val range: IntRange)

    /** Called after every text edit (not after re-colouring), on the thread that made it. */
    var onModified: () -> Unit = {}

    /** Called whenever the caret moves, with 1-based [line] and [column] (ticket 11). */
    var onCaretMoved: (line: Int, column: Int) -> Unit = { _, _ -> }

    /**
     * Right-click "Go to Line". The editor owns the menu, the panel owns the dialog: a
     * second copy of the prompt here would be one more thing to keep in sync.
     */
    var onGoToLine: () -> Unit = {}

    /**
     * Ctrl+Space and Ctrl+backslash (tickets v6-02/03). The editor owns the text, the window
     * owns the session, so the keys are advertised here and answered there — the same split
     * as every other action that needs a document or a process.
     */
    var onCompleteRequested: () -> Unit = {}

    var onCallTipRequested: () -> Unit = {}

    /**
     * A clipboard action the system refused. The panel replaces this to also tell the user;
     * the default keeps a standalone editor's failure in the log (ADR-0069).
     */
    internal var onClipboardFailed: (Throwable) -> Unit = { failure ->
        Log.write("[editor] clipboard action failed: ${failure.javaClass.name}: ${failure.message}")
    }

    /** Current point size; Ctrl+wheel changes it, the gutter follows (ADR-0043). */
    val fontSize: Int get() = textSize.size

    /** The family actually on the text pane, so a test can see what the window is drawn in. */
    internal fun fontFamily(): String = textPane.font.family

    /** The platform's menu modifier: Ctrl on Windows/Linux, Command on macOS. */
    private val menuShortcut: Int
        get() = java.awt.Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx

    /** Test seam for the typing-aid controllers, which act on the text component itself. */
    internal fun textComponent(): JTextComponent = textPane

    private var lineNumbersVisible = true

    /**
     * Shows or hides the line-number column (ticket 04). The gutter is the scroll pane's row
     * header, so removing it gives the width back to the text instead of leaving an empty
     * strip that still looks like a gutter.
     */
    fun setLineNumbersVisible(visible: Boolean) {
        if (visible == lineNumbersVisible) return
        lineNumbersVisible = visible
        scrollPane.setRowHeaderView(if (visible) gutter else null)
    }

    /** Test seam: whether the column is currently drawn. */
    internal fun lineNumbersVisible(): Boolean = lineNumbersVisible

    private var codeContextVisible = true

    /** Indentation width for this editor (ADR-0045); the window sets it on every tab. */
    private var indentStyle = IndentStyle()

    /** Applies a new indentation width to future Enter, Tab, Backspace and block edits. */
    fun setIndentWidth(width: Int) {
        indentStyle = IndentStyle.of(width)
    }

    internal fun indentWidth(): Int = indentStyle.width

    /**
     * The font the body is actually drawn in, for printing (ticket A7). Printing should look
     * like the page the user was reading, and this is the only place that knows both the
     * family and the shared size.
     */
    internal fun textFont(): Font = textPane.font

    /** Shows or hides the block-context strip (ticket 02). Width-independent by design. */
    fun setCodeContextVisible(visible: Boolean) {
        codeContextVisible = visible
        refreshCodeContext()
    }

    internal fun codeContextVisible(): Boolean = codeContextVisible

    /** Test seam: what the strip currently says, one header per line. */
    internal fun codeContextText(): String = if (contextStrip.isVisible) contextStrip.text else ""

    /**
     * Recomputes the strip from the caret's line. One space per level (the outermost block sits
     * flush left) rather than a real indent: the strip is a hint about nesting, and reproducing
     * a four-space indent four levels deep would push the header text off a narrow editor.
     */
    private fun refreshCodeContext() {
        if (!codeContextVisible) {
            contextStrip.isVisible = false
            return
        }
        // Only the lines above the caret matter, so copy just that prefix instead of the
        // whole document on every keystroke (ADR-0061).
        val caretLine = lineOf(textPane.caretPosition)
        val root = textPane.document.defaultRootElement
        val lineStart = root.getElement((caretLine - 1).coerceIn(0, root.elementCount - 1)).startOffset
        val prefix = textPane.document.getText(0, lineStart)
        val headers = CodeContext.headers(prefix, caretLine)
        if (headers.isEmpty()) {
            contextStrip.isVisible = false
            return
        }
        contextStrip.text = headers.joinToString("\n") { " ".repeat((it.depth - 1).coerceIn(0, 8)) + it.text }
        contextStrip.preferredSize = Dimension(0, contextStrip.getFontMetrics(contextStrip.font).height * headers.size + 6)
        contextStrip.isVisible = true
        contextStrip.revalidate()
        revalidate()
    }

    /**
     * Declared up here rather than next to [installContextMenu]: Kotlin runs property
     * initialisers and `init` blocks in source order, so a field declared after the `init`
     * block would still be null when that block calls into it.
     */
    private val contextMenu = JPopupMenu()

    init {
        highlightTimer.isRepeats = false
        scrollPane.setRowHeaderView(gutter)
        scrollPane.verticalScrollBar.unitIncrement = 18
        add(contextStrip, BorderLayout.NORTH)
        add(scrollPane, BorderLayout.CENTER)
        refreshCodeContext()

        // Ctrl+C/X/V, the context menu and the panel's edit verbs all look actions up in this
        // map; guarding the entries here catches the clipboard's IllegalStateException before
        // it reaches the event thread (ADR-0069).
        textPane.guardClipboardActions { onClipboardFailed(it) }

        textPane.document.addUndoableEditListener(undoListener)
        textPane.document.addDocumentListener(object : DocumentListener {
            // changedUpdate is fired by our own colouring; only real text edits count.
            override fun insertUpdate(e: DocumentEvent) = onTextEdited()
            override fun removeUpdate(e: DocumentEvent) = onTextEdited()
            override fun changedUpdate(e: DocumentEvent) = Unit
        })

        textPane.addCaretListener {
            onCaretMoved(caretLine(), caretColumn())
            updateBracketMatch()
            refreshCodeContext()
        }
        installContextMenu()
        installZoom()
        bindKeys()
        // A zoom anywhere — this editor's wheel, the console's wheel, the Format menu — lands
        // here too, otherwise the tabs would drift apart one Ctrl+wheel at a time.
        unsubscribers += textSize.onChange { applyTextFont() }
        unsubscribers += textFace.onChange { applyTextFont() }
        // The revealed line is a hint, not a state: the moment the user goes back to editing
        // or moves the mouse over the text, it has served its purpose.
        textPane.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = clearTemporaryMark()
        })
        textPane.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                clearTemporaryMark()
                if (e.isPopupTrigger) rightClickAt(textPane.viewToModel2D(e.point))
            }

            // Windows reports the trigger on press, macOS/Linux on release; handling both is
            // cheaper than remembering which platform this build runs on.
            override fun mouseReleased(e: MouseEvent) {
                if (e.isPopupTrigger) rightClickAt(textPane.viewToModel2D(e.point))
            }
        })
        highlight()
    }

    fun text(): String = textPane.text

    /** Document length without materialising the whole text; the dirty check's fast path. */
    fun textLength(): Int = textPane.document.length

    /**
     * Shows [line] (1-based) and selects it (ticket 04). With a [column] the selection starts
     * at that column instead, which is what a compiler diagnostic points at.
     *
     * The line also gets a temporary background mark: selection is easy to miss when the
     * caret was somewhere else a moment ago. The mark lives in the highlighter, never in the
     * document, so it costs nothing in the undo history and disappears on the next edit or
     * mouse move.
     */
    fun reveal(line: Int, column: Int? = null) {
        val document = textPane.document
        val element = lineElement(line) ?: return

        val start = element.startOffset
        val end = contentEnd(document, element)
        val from = column?.let { (start + it - 1).coerceIn(start, end) } ?: start

        textPane.setCaretPosition(from)
        textPane.moveCaretPosition(end)
        markRevealedLine(start, end)
        scrollIntoView(start, end)
        textPane.requestFocusInWindow()
    }

    /**
     * Highlights every diagnostic that has a line, one mark per diagnostic (ticket 04).
     * Callers pass the errors of the run that just happened; an empty list clears the marks.
     */
    fun showDiagnostics(diagnostics: List<ScriptDiagnostic>) {
        clearErrorMarks()
        clearTemporaryMark()

        val document = textPane.document
        val marked = mutableListOf<Pair<Int, Int>>()

        diagnostics.forEach { diagnostic ->
            val line = diagnostic.line ?: return@forEach
            val element = elementFor(line) ?: return@forEach
            val start = element.startOffset
            val end = contentEnd(document, element)
            // The compiler reports where the error starts, not how long it is: mark from
            // that column to the end of the line rather than guessing a length.
            val from = diagnostic.column?.let { (start + it - 1).coerceIn(start, end) } ?: start
            if (from >= end || (from to end) in marked) return@forEach
            marked += from to end
            val tag = textPane.highlighter.addHighlight(from, end, errorPainter)
            errorMarks += Mark(tag, from until end)
        }
    }

    fun setText(source: String) {
        textPane.text = source
        undoManager.discardAllEdits()
        typingRun = null
        textPane.caretPosition = 0
        clearErrorMarks()
        clearTemporaryMark()
        highlight()
    }

    fun focus() = textPane.requestFocusInWindow()

    /** Releases the shared listener registrations when the tab owning this editor is closed. */
    fun dispose() {
        unsubscribers.forEach { it() }
        unsubscribers.clear()
        highlightTimer.stop()
    }

    fun hasFocusInEditor(): Boolean = textPane.hasFocus()

    fun undo() {
        typingRun = null
        if (undoManager.canUndo()) undoManager.undo() else Unit
    }

    fun redo() {
        typingRun = null
        if (undoManager.canRedo()) undoManager.redo() else Unit
    }

    /**
     * Inserts at the caret as a real document edit, so it lands in the undo history.
     *
     * A seam for tests that need "the user typed something" without a keyboard: [setText]
     * deliberately discards the history, which makes it useless for undo assertions.
     */
    internal fun type(text: String) {
        val document = textPane.document
        val at = textPane.caretPosition
        try {
            document.insertString(at, text, null)
        } catch (outside: BadLocationException) {
            throw IllegalStateException("caret $at is outside the document", outside)
        }
        // Not `caretPosition + length`: with a UI installed the caret has already moved to
        // the end of the inserted text, so adding again would walk past the document.
        textPane.caretPosition = at + text.length
    }

    /**
     * Test seam: presses the key [char] is bound to, the way a keyboard would. Falls back to
     * a plain insertion when nothing is bound, so it also works for ordinary characters.
     */
    internal fun pressKey(char: Char) {
        val actionKey = textPane.inputMap.get(KeyStroke.getKeyStroke(char))
        val action = actionKey?.let { textPane.actionMap.get(it) }
        if (action == null) type(char.toString()) else action.actionPerformed(event())
    }

    /** Test seam: waits for a run to end the way a cursor move does. */
    internal fun moveCaretTo(offset: Int) {
        textPane.caretPosition = offset.coerceIn(0, textPane.document.length)
    }

    /**
     * Test seam: presses a key that has no character of its own (Home, Backspace) through the
     * pane's own bindings, so the test exercises the wiring rather than a copy of the rule.
     */
    internal fun pressKeyCode(code: Int, shift: Boolean = false, alt: Boolean = false, control: Boolean = false) {
        var modifiers = 0
        if (shift) modifiers = modifiers or KeyEvent.SHIFT_DOWN_MASK
        if (alt) modifiers = modifiers or KeyEvent.ALT_DOWN_MASK
        if (control) modifiers = modifiers or InputEvent.CTRL_DOWN_MASK
        val actionKey = textPane.inputMap.get(KeyStroke.getKeyStroke(code, modifiers)) ?: return
        textPane.actionMap.get(actionKey)?.actionPerformed(event())
    }

    // ---- search and region editing (ticket 05) -----------------------------

    fun lineCount(): Int = textPane.document.defaultRootElement.elementCount

    fun caretOffset(): Int = textPane.caretPosition

    /**
     * Test seam: puts the caret at [offset] without selecting anything. [reveal] always selects
     * to the end of the line, which is right for "jump here" and wrong for asking what the
     * caret is on.
     */
    internal fun placeCaret(offset: Int) {
        textPane.caretPosition = offset.coerceIn(0, textPane.document.length)
    }

    /** Reveals 1-based [line] and reports whether it exists; the find bar relies on both. */
    fun goToLine(line: Int, column: Int? = null): Boolean {
        if (line < 1 || line > lineCount()) return false
        reveal(line, column)
        return true
    }

    fun findMatches(query: String, options: Search.Options, labels: AppText = this.labels): List<IntRange> =
        Search.findAll(text(), query, options, labels)

    /** The same search, with the error a broken pattern produces and the pattern itself. */
    fun findResult(query: String, options: Search.Options, labels: AppText = this.labels): Search.Result =
        Search.find(text(), query, options, labels)

    /**
     * Paints every match; marks live in the highlighter, never in the document.
     *
     * Capped like the console's marks: a single-character query in a large file otherwise
     * adds tens of thousands of highlights on the EDT.
     */
    fun showMatches(ranges: List<IntRange>) {
        clearMatchMarks()
        ranges.take(MAX_MATCH_MARKS).forEach { range ->
            val tag = textPane.highlighter.addHighlight(range.first, range.last + 1, matchPainter)
            matchMarks += Mark(tag, range.first until range.last + 1)
        }
    }

    fun select(range: IntRange) {
        textPane.select(range.first, range.last + 1)
        scrollIntoView(range.first, range.last + 1)
    }

    /** Replaces one match as a single undo step, never as the tail of the user's typing. */
    fun replace(range: IntRange, replacement: String, label: String = labels["find.replace"]) {
        replaceRangeRecorded(range.first, range.last + 1 - range.first, replacement, label)
    }

    /**
     * Replaces every match in one step (ticket 05). Doing it as N separate edits would make
     * `Ctrl+Z` walk back N times, which is not what undoing "replace all" means.
     */
    fun replaceAll(ranges: List<IntRange>, replacement: String, label: String = labels["editor.replaceAllLabel"]): Int =
        replaceAll(ranges.map { it to replacement }, label)

    /**
     * The same, with one replacement per match — what a regex needs, because `\1` means a
     * different string for every hit.
     */
    fun replaceAll(edits: List<Pair<IntRange, String>>, label: String = labels["editor.replaceAllLabel"]): Int {
        if (edits.isEmpty()) return 0
        var updated = text()
        edits.sortedByDescending { it.first.first }.forEach { (range, replacement) ->
            updated = updated.replaceRange(range.first, range.last + 1, replacement)
        }
        applyTextEdit(updated, label)
        return edits.size
    }

    fun toggleComment(): Boolean = applyLineEdit(labels["editor.commentLabel"]) { start, end ->
        LineEdits.toggleComment(text(), start, end)
    }

    fun indentSelection(): Boolean = applyLineEdit(labels["editor.indentLabel"]) { start, end ->
        LineEdits.indent(text(), start, end, indentStyle)
    }

    fun outdentSelection(): Boolean = applyLineEdit(labels["editor.outdentLabel"]) { start, end ->
        LineEdits.outdent(text(), start, end, indentStyle)
    }

    /**
     * Applies a line-scoped edit and puts the selection back on the same lines.
     *
     * Replacing the whole text collapses the selection to the caret, which would make a
     * second `Ctrl+/` act on one line instead of the block the user still sees highlighted.
     */
    private fun applyLineEdit(label: String, edit: (Int, Int) -> String): Boolean {
        val start = textPane.selectionStart
        val end = textPane.selectionEnd
        val root = textPane.document.defaultRootElement
        val firstLine = root.getElementIndex(start)
        val lastLine = root.getElementIndex(if (end > start) end - 1 else start)
        if (!applyTextEdit(edit(start, end), label)) return false
        val lines = textPane.document.defaultRootElement
        val from = lines.getElement(firstLine.coerceIn(0, lines.elementCount - 1)).startOffset
        val to = lines.getElement(lastLine.coerceIn(0, lines.elementCount - 1)).endOffset
        textPane.select(from, to)
        return true
    }

    /** Cleans trailing whitespace on the document itself, so undo can put it back. */
    fun trimTrailingWhitespace(): Boolean =
        applyTextEdit(LineEdits.trimTrailingWhitespace(text()), labels["editor.trimLabel"])

    /**
     * IDLE's Format → Strip Trailing Whitespace: line tails *and* the end of the file (v8-01).
     *
     * A separate entrance from [trimTrailingWhitespace] on purpose — that one is the save
     * policy, this one is the command the user asks for. They share the per-line rule inside
     * [LineEdits] instead of one calling the other through the editor, so changing one policy
     * cannot drag the other along.
     */
    fun rstripDocument(): Boolean =
        applyTextEdit(LineEdits.rstrip(text()), labels["editor.trimLabel"])

    /**
     * Ends the document with a line break before it goes to disk (ADR-0038).
     *
     * Done as a real edit rather than while writing, because the file and the buffer have to
     * stay byte-identical: a document that is not what was saved would report itself dirty
     * on the next external-change check.
     */
    fun ensureTrailingNewline(): Boolean {
        if (text().endsWith("\n")) return false
        // The insertion is a programmatic change, so it must not be absorbed into a typing
        // run from before the save and become undoable as one step with the user's typing.
        typingRun = null
        try {
            textPane.document.insertString(textPane.document.length, "\n", null)
        } catch (outside: BadLocationException) {
            return false
        }
        return true
    }

    private fun applyTextEdit(newText: String, label: String): Boolean {
        if (newText == text()) return false
        replaceWholeText(newText, label)
        return true
    }

    private fun replaceWholeText(newText: String, label: String) {
        val before = text()
        replaceSilently(newText)
        undoManager.addEdit(WholeTextEdit(before, newText, label))
        clearTemporaryMark()
        highlight()
    }

    /** Replaces the document without recording edits at all. */
    private fun replaceSilently(newText: String) {
        // A whole-text replacement is a boundary: whatever typing run came before must not
        // absorb characters typed afterwards against the old offsets.
        typingRun = null
        val document = textPane.document
        val caret = textPane.caretPosition.coerceAtMost(newText.length)
        withoutRecording {
            document.remove(0, document.length)
            document.insertString(0, newText, null)
        }
        textPane.caretPosition = caret
    }

    /** Runs [block] with the undo listener detached, so a programmatic fix is not its own step. */
    private fun withoutRecording(block: () -> Unit) {
        val document = textPane.document
        document.removeUndoableEditListener(undoListener)
        try {
            block()
        } catch (outside: BadLocationException) {
            // The document changed under the programmatic edit; nothing to repair.
        } finally {
            document.addUndoableEditListener(undoListener)
        }
    }

    // ---- undo granularity (ticket 36) --------------------------------------

    /**
     * Feeds every document edit to the undo manager, merging consecutive single characters
     * of the same class into one step (IDLE's `Command.merge`).
     *
     * A run is broken by anything that is not one contiguous character insert — a paste, a
     * region edit, a delete, or typing after the caret jumped somewhere else.
     */
    private fun recordEdit(edit: UndoableEdit) {
        val run = typingRun
        if (run != null && run.absorb(edit)) return
        // The run *is* what goes into the undo manager: adding the raw document event and a
        // separate run would leave the run extending an edit nobody can undo.
        val next = typingRunStartingAt(edit)
        typingRun = next
        undoManager.addEdit(next ?: edit)
    }

    /** A run if [edit] is a single character insertion, otherwise null. */
    private fun typingRunStartingAt(edit: UndoableEdit): TypingRun? {
        val event = edit as? AbstractDocument.DefaultDocumentEvent ?: return null
        if (event.type != DocumentEvent.EventType.INSERT || event.length != 1) return null
        val char = insertedChar(event) ?: return null
        return TypingRun(event.offset, CharKind.of(char), StringBuilder().append(char))
    }

    /**
     * One undoable run of typed characters. The characters are already in the document when
     * this is created, so undo simply deletes the range and redo puts the text back.
     *
     * Deletes are deliberately not merged: their text is gone by the time the listener runs,
     * and catching it would mean a document filter — a global hook for a smaller annoyance.
     */
    private inner class TypingRun(
        private val offset: Int,
        private val kind: CharKind,
        private val text: StringBuilder
    ) : AbstractUndoableEdit() {

        fun absorb(edit: UndoableEdit): Boolean {
            val event = edit as? AbstractDocument.DefaultDocumentEvent ?: return false
            if (event.type != DocumentEvent.EventType.INSERT || event.length != 1) return false
            if (event.offset != offset + text.length) return false
            val char = insertedChar(event) ?: return false
            if (CharKind.of(char) != kind) return false
            text.append(char)
            return true
        }

        override fun undo() {
            super.undo()
            withoutRecording { textPane.document.remove(offset, text.length) }
            textPane.caretPosition = offset.coerceAtMost(textPane.document.length)
        }

        override fun redo() {
            super.redo()
            withoutRecording { textPane.document.insertString(offset, text.toString(), null) }
            textPane.caretPosition = (offset + text.length).coerceAtMost(textPane.document.length)
        }
    }

    private fun insertedChar(event: AbstractDocument.DefaultDocumentEvent): Char? = try {
        event.document.getText(event.offset, 1).firstOrNull()
    } catch (outside: BadLocationException) {
        null
    }

    /** IDLE's three-way split: a word, a line break, or a run of punctuation. */
    private enum class CharKind {
        ALPHANUMERIC, NEWLINE, OTHER;

        companion object {
            fun of(char: Char): CharKind = when {
                char == '\n' -> NEWLINE
                char.isLetterOrDigit() || char == '_' -> ALPHANUMERIC
                else -> OTHER
            }
        }
    }

    private inner class WholeTextEdit(
        private val before: String,
        private val after: String,
        private val label: String
    ) : AbstractUndoableEdit() {
        override fun getPresentationName(): String = label

        override fun undo() {
            super.undo()
            replaceSilently(before)
            highlight()
        }

        override fun redo() {
            super.redo()
            replaceSilently(after)
            highlight()
        }
    }

    /** Exposed so tests can prove colouring never lands in the undo history. */
    internal fun canUndo(): Boolean = undoManager.canUndo()

    fun cut() = textPane.actionMap.let { it.get(DefaultEditorKit.cutAction)?.actionPerformed(event()) }

    fun copy() = textPane.actionMap.let { it.get(DefaultEditorKit.copyAction)?.actionPerformed(event()) }

    fun paste() = textPane.actionMap.let { it.get(DefaultEditorKit.pasteAction)?.actionPerformed(event()) }

    fun selectAll() = textPane.selectAll()

    // ---- caret, zoom and the context menu (ticket 11) -----------------------

    /** 1-based line the caret sits on. */
    fun caretLine(): Int = lineOf(textPane.caretPosition)

    /** 1-based column the caret sits at, counted from the start of its line. */
    fun caretColumn(): Int = columnOf(textPane.caretPosition)

    /**
     * Puts the caret at a 1-based [line] / [column] without selecting anything.
     *
     * [goToLine] is the wrong tool for this: it reveals a line, which means selecting it, so
     * the caret ends up at the end of the line rather than where the caller asked.
     */
    internal fun placeCaret(line: Int, column: Int) {
        val document = textPane.document
        val root = document.defaultRootElement
        val index = (line - 1).coerceIn(0, root.elementCount - 1)
        val element = root.getElement(index)
        val start = element.startOffset
        val end = contentEnd(document, element)
        textPane.caretPosition = (start + column - 1).coerceIn(start, end)
    }

    private fun lineOf(offset: Int): Int {
        val root = textPane.document.defaultRootElement
        return root.getElementIndex(offset.coerceIn(0, textPane.document.length)) + 1
    }

    private fun columnOf(offset: Int): Int {
        val root = textPane.document.defaultRootElement
        val index = root.getElementIndex(offset.coerceIn(0, textPane.document.length))
        return offset.coerceIn(0, textPane.document.length) - root.getElement(index).startOffset + 1
    }

    /**
     * Grows or shrinks the text by [delta] points, clamped to a readable range.
     *
     * The size itself lives in the shared [textSize], so this changes every text surface in
     * the window, not just this editor; [applyTextFont] does the local part.
     *
     * Returns the size actually applied, so the caller can tell a clamped no-op from a step.
     */
    fun adjustFontSize(delta: Int): Int = textSize.adjust(delta)

    /**
     * Applies the shared family and size to this editor and the two things that must not
     * drift from it: the gutter (whose numbers would otherwise keep the old face and size
     * while the lines they label change — they would stay aligned but look wrong) and the
     * block-context strip.
     */
    private fun applyTextFont() {
        val size = textSize.size
        textPane.font = Font(textFace.family, Font.PLAIN, size)
        gutter.followFont(textPane.font)
        contextStrip.font = Font(textFace.family, Font.PLAIN, (size - 1).coerceAtLeast(1))
        refreshCodeContext()
        textPane.revalidate()
        textPane.repaint()
    }

    internal fun hasContextMenuItem(label: String): Boolean =
        contextMenu.components.any { (it as? JMenuItem)?.text == label }

    /** Fires a menu item as if clicked, so a test can prove the wiring without a Robot. */
    internal fun clickContextMenuItem(label: String): Boolean {
        val item = contextMenu.components.mapNotNull { it as? JMenuItem }.firstOrNull { it.text == label }
            ?: return false
        item.doClick()
        return true
    }

    /**
     * Delivers a wheel event to the pane exactly as the platform would, so the Ctrl check in
     * [installZoom] is exercised rather than re-implemented by the test.
     */
    internal fun dispatchWheel(rotation: Int, control: Boolean) {
        val modifiers = if (control) InputEvent.CTRL_DOWN_MASK else 0
        textPane.dispatchEvent(
            MouseWheelEvent(
                textPane,
                MouseEvent.MOUSE_WHEEL,
                System.currentTimeMillis(),
                modifiers,
                0,
                0,
                0,
                false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL,
                1,
                rotation
            )
        )
    }

    /**
     * Cut/Copy/Paste delegate to the text pane's own actions instead of re-implementing
     * clipboard handling, and Go to Line goes through the panel. They are plain items with a
     * listener rather than `JMenuItem(action)` because Swing's actions carry English names and
     * mutating those would rename the menu everywhere they are reused.
     */
    private fun installContextMenu() {
        fun forward(source: String, label: String) = JMenuItem(label).apply {
            addActionListener { textPane.actionMap.get(source)?.actionPerformed(event()) }
        }
        contextMenu.add(forward(DefaultEditorKit.cutAction, labels["editor.cut"]))
        contextMenu.add(forward(DefaultEditorKit.copyAction, labels["editor.copy"]))
        contextMenu.add(forward(DefaultEditorKit.pasteAction, labels["editor.paste"]))
        contextMenu.addSeparator()
        contextMenu.add(JMenuItem(labels["editor.goToLine"]).apply { addActionListener { onGoToLine() } })
        textPane.componentPopupMenu = contextMenu
    }

    /**
     * Where a right-click puts the caret (ticket 05). Swing does not move the caret to a
     * right-click by itself, so Paste from the context menu would otherwise insert at
     * wherever the caret happened to be — the one thing users notice immediately about a
     * hand-rolled menu.
     *
     * A click **inside** an existing selection is the exception: moving the caret collapses
     * the selection first, and then the 「复制」 in the very menu about to open has nothing to
     * copy. IDLE draws the same line (`editor.py:508-518`), so this is parity, not invention.
     */
    internal fun rightClickAt(offset: Int) {
        if (offset < 0 || offset > textPane.document.length) return
        val start = textPane.selectionStart
        val end = textPane.selectionEnd
        if (start < end && offset in start..end) return
        textPane.caretPosition = offset
    }

    private fun installZoom() {
        textPane.addMouseWheelListener { event ->
            if (!event.isControlDown) return@addMouseWheelListener
            // Consumed, or the wheel would also scroll and the text would jump while resizing.
            event.consume()
            adjustFontSize(if (event.wheelRotation < 0) 1 else -1)
        }
    }

    /** Argument for "Send to REPL": current selection, or the caret's line. */
    fun selectedOrLineText(): String = SelectionTarget.textAt(
        text = textPane.text,
        selectionStart = textPane.selectionStart,
        selectionEnd = textPane.selectionEnd,
        caret = textPane.caretPosition
    )

    private fun onTextEdited() {
        refreshCodeContext()
        clearTemporaryMark()
        onModified()
        highlightTimer.restart()
    }

    /** Colour the document without recording attribute edits in the undo history. */
    private fun highlight() {
        val document = textPane.document
        document.removeUndoableEditListener(undoListener)
        try {
            highlighter.applyTo(textPane.styledDocument)
        } finally {
            document.addUndoableEditListener(undoListener)
        }
    }

    private fun bindKeys() {
        val inputMap = textPane.inputMap

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "ktsidle.newline")
        textPane.actionMap.put("ktsidle.newline", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                val indent = IndentationPolicy.indentAfterNewline(textPane.text, textPane.caretPosition, indentStyle)
                textPane.replaceSelection("\n$indent")
            }
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "ktsidle.indent")
        textPane.actionMap.put("ktsidle.indent", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                // A selection indents every line it touches; a bare caret is either inside the
                // line's text or in its leading whitespace, and IDLE treats those differently
                // (ticket v5-08): inside the text Tab fills to the next tab stop, after nothing
                // but whitespace it adds one level, because there it is setting the indent.
                if (textPane.selectionStart != textPane.selectionEnd) {
                    indentSelection()
                } else {
                    val prefix = linePrefixBeforeCaret()
                    val insertion = if (prefix.isBlank()) indentStyle.unit else TabStops.padTo(prefix, indentStyle.width)
                    textPane.replaceSelection(insertion)
                }
            }
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK), "ktsidle.outdent")
        textPane.actionMap.put("ktsidle.outdent", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                if (textPane.selectionStart != textPane.selectionEnd) outdentSelection()
                else outdentCurrentLine()
            }
        })

        // A closer at the start of a line belongs to the block it closes, not one level
        // inside it (ticket 35). Only the three characters that can close a bracket are
        // intercepted; everything else still goes through the default typed action.
        listOf('}', ')', ']').forEach { closer -> bindCloser(closer) }

        // Home toggles between the first non-blank column and the line start (ticket 42),
        // and Backspace backs out one indent level (ticket 43). Ctrl+Home is left alone: it
        // means "start of document" and Swing's default binding is already right.
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_HOME, 0), "ktsidle.home")
        textPane.actionMap.put("ktsidle.home", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = moveHome(extend = false)
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_HOME, KeyEvent.SHIFT_DOWN_MASK), "ktsidle.homeExtend")
        textPane.actionMap.put("ktsidle.homeExtend", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = moveHome(extend = true)
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, 0), "ktsidle.backspace")
        textPane.actionMap.put("ktsidle.backspace", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                // Everything this rule does not cover has to reach Swing's own action, or
                // intercepting the key would silently break "delete one character".
                if (!backspaceIndent()) {
                    textPane.actionMap.get(DefaultEditorKit.deletePrevCharAction)?.actionPerformed(event())
                }
            }
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, InputEvent.ALT_DOWN_MASK), "ktsidle.expandWord")
        textPane.actionMap.put("ktsidle.expandWord", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                expandWord()
            }
        })

        // ADR-0031: the menu is the only registry, and the editor repeats only the keys that
        // act on its own text. Both are offered right here so the caret does not have to
        // leave the document for the menu to work (tickets v6-02/03).
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, menuShortcut), "ktsidle.complete")
        textPane.actionMap.put("ktsidle.complete", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = onCompleteRequested()
        })
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SLASH, menuShortcut), "ktsidle.callTip")
        textPane.actionMap.put("ktsidle.callTip", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = onCallTipRequested()
        })

        // IDLE's remove-selection is Esc (config-keys.def:34). Swing binds nothing to the key,
        // so before this the only way to drop a selection was to click somewhere else
        // (ticket v5-07). Collapsing onto the caret — not the selection anchor — is what Tk
        // does when the `sel` tag goes away: the insert mark has not moved.
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "ktsidle.clearSelection")
        textPane.actionMap.put("ktsidle.clearSelection", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                val caret = textPane.caretPosition
                textPane.select(caret, caret)
            }
        })

        // IDLE's center-insert (config-keys.def:15). Like Esc above it is a key with no menu
        // item behind it — IDLE has none in `menudefs` either — so it is also carried in the
        // reference's no-menu rows (ADR-0031, ticket v11-01).
        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_L, menuShortcut), "ktsidle.centerInsert")
        textPane.actionMap.put("ktsidle.centerInsert", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = centerInsert()
        })
    }

    /**
     * The text between the start of the caret's line and the caret — what a Tab stop is
     * measured from (ticket v5-08).
     *
     * Read from the document text rather than from a row view: `Utilities.getRowStart` needs
     * the component laid out, and Tab has to work in a pane no test ever realised.
     */
    private fun linePrefixBeforeCaret(): String {
        val caret = textPane.caretPosition
        val text = textPane.text
        val searchFrom = caret - 1
        val newline = if (searchFrom < 0) -1 else text.lastIndexOf('\n', searchFrom)
        return text.substring(newline + 1, caret)
    }

    /**
     * Home, and Shift+Home as the same motion with the anchor held (ticket 42).
     *
     * Extending works from the anchor rather than by sorting both ends: moving the caret to
     * the anchor first and then to the target leaves `mark` at the anchor, so the selection
     * keeps the direction the user built it in. Two absolute [JTextPane.setCaretPosition]
     * calls would flatten that, and the next Shift+Home would jump to the wrong side.
     */
    private fun moveHome(extend: Boolean) {
        val caret = textPane.caretPosition
        val target = CaretMotion.homeTarget(textPane.text, caret)
        if (!extend) {
            textPane.caretPosition = target
        } else {
            val start = textPane.selectionStart
            val end = textPane.selectionEnd
            val anchor = when {
                start == end -> caret
                caret == end -> start
                else -> end
            }
            textPane.caretPosition = anchor
            textPane.moveCaretPosition(target)
        }
        scrollCaretToView()
    }

    /**
     * Deletes back to the previous indentation stop, in one undo step (ticket 43).
     *
     * One [Document.remove] call is one undoable edit, so Ctrl+Z puts the
     * whole indent level back. Returns false when the default action should run instead.
     */
    private fun backspaceIndent(): Boolean {
        if (textPane.selectionStart != textPane.selectionEnd) return false
        val plan = CaretMotion.backspacePlan(textPane.text, textPane.caretPosition, indentStyle.width) ?: return false
        return try {
            textPane.document.remove(plan.from, plan.length)
            textPane.caretPosition = plan.from
            true
        } catch (outside: BadLocationException) {
            false
        }
    }

    private fun scrollCaretToView() {
        val rect = runCatching { textPane.modelToView2D(textPane.caretPosition) }.getOrNull() ?: return
        textPane.scrollRectToVisible(rect.bounds)
    }

    /**
     * IDLE's `center-insert` (Ctrl+L; `config-keys.def:15` binds `Control-l` in every key set,
     * and no menu holds it). Puts the caret's line in the middle of the visible band instead of
     * merely somewhere inside it, which is what makes the key worth having: after a jump the
     * eye gets the whole surrounding block, not a line at the bottom edge (ticket v11-01).
     */
    fun centerInsert() {
        val span = viewportScroll.visibleLines() ?: return
        viewportScroll.scrollLineToTop(CenterInsert.topLine(caretLine(), span.first, span.last))
    }

    /** Test seam: the lines the view is showing, once the editor has been laid out. */
    internal fun visibleLines(): IntRange? = viewportScroll.visibleLines()

    private fun bindCloser(closer: Char) {
        val action = "ktsidle.close$closer"
        textPane.inputMap.put(KeyStroke.getKeyStroke(closer), action)
        textPane.actionMap.put(action, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                insertCloser(closer)
            }
        })
    }

    /**
     * Inserts [closer], first moving the line to its block's column when the line holds only
     * whitespace.
     *
     * The re-indent and the closer land as **one recorded replacement**: undoing a silent
     * re-indent first and then an insert left the undo history with an offset and length from
     * before the silent edit, so the next Ctrl+Z deleted unrelated characters.
     */
    private fun insertCloser(closer: Char) {
        val caret = textPane.caretPosition
        val indent = IndentationPolicy.indentForCloser(textPane.text, caret, closer)
        if (indent != null) {
            val document = textPane.document
            val root = document.defaultRootElement
            val lineStart = root.getElement(root.getElementIndex(caret)).startOffset
            val current = document.getText(lineStart, caret - lineStart)
            if (current != indent) {
                replaceRangeRecorded(lineStart, current.length, indent + closer, labels["editor.indentLabel"])
                textPane.caretPosition = lineStart + indent.length + 1
                return
            }
        }
        textPane.replaceSelection(closer.toString())
    }

    /** Replaces [length] characters at [start] as one undoable step, clearing any typing run. */
    internal fun replaceRangeRecorded(start: Int, length: Int, replacement: String, label: String) {
        typingRun = null
        val before = textPane.document.getText(start, length)
        withoutRecording {
            textPane.document.remove(start, length)
            textPane.document.insertString(start, replacement, null)
        }
        undoManager.addEdit(RangeEdit(start, before, replacement, label))
    }

    /** Completion replaces its prefix as one recorded step, never as more typed characters. */
    internal fun replaceCompletion(start: Int, length: Int, replacement: String) {
        replaceRangeRecorded(start, length, replacement, labels["editor.completeLabel"])
    }

    /** One small recorded replacement; used where a programmatic correction must stay atomic. */
    private inner class RangeEdit(
        private val start: Int,
        private val before: String,
        private val after: String,
        private val label: String
    ) : AbstractUndoableEdit() {
        override fun getPresentationName(): String = label

        override fun undo() {
            super.undo()
            apply(before)
        }

        override fun redo() {
            super.redo()
            apply(after)
        }

        private fun apply(text: String) {
            typingRun = null
            withoutRecording {
                textPane.document.remove(start, after.length)
                textPane.document.insertString(start, text, null)
            }
            textPane.caretPosition = (start + text.length).coerceAtMost(textPane.document.length)
        }
    }

    /** Shift+Tab removes one indent unit (or the equivalent spaces) from the caret's line. */
    private fun outdentCurrentLine() {
        val document = textPane.document
        val caret = textPane.caretPosition
        val root = document.getDefaultRootElement()
        val lineStart = root.getElement(root.getElementIndex(caret)).startOffset
        val line = try {
            document.getText(lineStart, caret - lineStart)
        } catch (_: BadLocationException) {
            return
        }
        // Only the contiguous run of leading spaces counts: counting spaces anywhere in the
        // first `width` characters ate the identifier on a line like `x = 1`.
        val removable = line.takeWhile { it == ' ' }.length.coerceAtMost(indentStyle.width)
        if (removable == 0) return
        try {
            document.remove(lineStart, removable)
        } catch (_: BadLocationException) {
            // Nothing to remove after all.
        }
    }

    /**
     * The event handed to Swing's own text actions.
     *
     * The source must be the text pane, not this panel: `TextAction.getTextComponent` looks at
     * the event source first and only falls back to the focused component, which is null
     * whenever the window is not focused — in a headless test that is always. Forwarding the
     * panel's own action event silently turned Cut/Paste (and the fallback in the smart
     * Backspace) into no-ops.
     */
    private fun event() = ActionEvent(textPane, ActionEvent.ACTION_PERFORMED, "")

    // ---- diagnostics (ticket 04) --------------------------------------------

    /**
     * Element for a 1-based line, clamped to the document. A file that ends with a newline
     * gets a phantom last line that no character covers; a diagnostic pointing past the end
     * belongs on the last line that actually holds text.
     */
    private fun lineElement(line: Int): Element? {
        val document = textPane.document
        val root = document.defaultRootElement
        if (root.elementCount == 0) return null
        var index = (line - 1).coerceIn(0, root.elementCount - 1)
        while (index > 0 && root.getElement(index).startOffset >= document.length) index--
        return root.getElement(index)
    }

    /** Element for a 1-based line, or null when [line] is past the last real line. */
    private fun elementFor(line: Int): Element? {
        if (line < 1) return null
        val document = textPane.document
        val root = document.defaultRootElement
        if (line > root.elementCount) return null
        val element = root.getElement(line - 1)
        return element.takeIf { it.startOffset < document.length }
    }

    /** End of the element's text, without the line break that terminates it. */
    private fun contentEnd(document: Document, element: Element): Int {
        val end = element.endOffset
        if (end <= element.startOffset) return end
        val last = runCatching { document.getText(end - 1, 1) }.getOrNull()
        return if (last == "\n") end - 1 else end
    }

    private fun markRevealedLine(start: Int, end: Int) {
        clearTemporaryMark()
        if (start >= end) return
        val tag = textPane.highlighter.addHighlight(start, end, revealPainter)
        revealMark = Mark(tag, start until end)
    }

    /** Takes every mark back out; `removeHighlight` throws when one is already gone. */
    private fun clearMarks(marks: MutableList<Mark>) {
        marks.forEach { mark -> runCatching { textPane.highlighter.removeHighlight(mark.tag) } }
        marks.clear()
    }

    /** Removes the temporary reveal mark; error marks are kept until the next run. */
    internal fun clearTemporaryMark() {
        val mark = revealMark ?: return
        revealMark = null
        runCatching { textPane.highlighter.removeHighlight(mark.tag) }
    }

    private fun clearErrorMarks() = clearMarks(errorMarks)

    private fun clearMatchMarks() = clearMarks(matchMarks)

    /**
     * Repaints the pair of brackets next to the caret (ticket 44).
     *
     * Runs on every caret move, which is why [BracketMatch.pairAround] returns before doing
     * any lexing unless the caret is actually sitting next to a bracket. An unpaired bracket
     * shows nothing rather than ringing: mid-expression, most brackets are unpaired for a
     * keystroke or two, and a bell on each of those would make typing noisy.
     */
    private fun updateBracketMatch() {
        clearBracketMarks()
        // Cheap character check before materialising the document text: ordinary caret moves
        // next to no bracket must not pay for a full text copy and lex.
        if (!nextToBracket()) return
        val pair = BracketMatch.pairAround(text(), textPane.caretPosition) ?: return
        listOf(pair.first, pair.second).forEach { offset ->
            runCatching {
                val tag = textPane.highlighter.addHighlight(offset, offset + 1, bracketPainter)
                bracketMarks += Mark(tag, offset until offset + 1)
            }
        }
    }

    private fun nextToBracket(): Boolean {
        val document = textPane.document
        val caret = textPane.caretPosition
        return isBracketAt(document, caret - 1) || isBracketAt(document, caret)
    }

    private fun isBracketAt(document: Document, offset: Int): Boolean {
        if (offset < 0 || offset >= document.length) return false
        val char = runCatching { document.getText(offset, 1) }.getOrNull()?.firstOrNull() ?: return false
        return char in "([{)]}"
    }

    private fun clearBracketMarks() = clearMarks(bracketMarks)

    /** Test seam: the ranges currently painted as a bracket pair. */
    internal fun bracketRanges(): List<IntRange> = bracketMarks.map { it.range }

    /**
     * Alt+/ : swap the word before the caret for the next word in the buffer sharing its
     * prefix (ticket 45). Returns false when there is nothing to offer.
     *
     * Goes through [applyTextEdit] rather than `replaceSelection`: replacing three characters
     * with five is two document edits in Swing, so it would take two Ctrl+Z presses to take
     * one expansion back.
     */
    fun expandWord(): Boolean {
        val expansion = WordExpander.expand(text(), textPane.caretPosition, expandCycle)
        if (expansion == null) {
            expandCycle = null
            return false
        }
        val updated = text().replaceRange(expansion.from, expansion.to, expansion.word)
        applyTextEdit(updated, labels["editor.expandWordLabel"])
        textPane.caretPosition = expansion.from + expansion.word.length
        expandCycle = expansion.next
        return true
    }

    private fun scrollIntoView(start: Int, end: Int) {
        val rect = runCatching { textPane.modelToView2D(end) }.getOrNull()
            ?: runCatching { textPane.modelToView2D(start) }.getOrNull()
            ?: return
        textPane.scrollRectToVisible(rect.bounds)
    }

    /** Test seam: the document ranges currently carrying an error background. */
    internal fun errorRanges(): List<IntRange> = errorMarks.map { it.range }

    /** Test seam: the ranges currently highlighted as search matches. */
    internal fun matchRanges(): List<IntRange> = matchMarks.map { it.range }

    /** Test seam: the document range of the temporary reveal mark, if any. */
    internal fun revealRange(): IntRange? = revealMark?.range

    /** Test seam: 1-based line of the selection start. */
    internal fun selectionLine(): Int =
        textPane.document.defaultRootElement.getElementIndex(textPane.selectionStart) + 1

    /** Test seam: text currently selected, so a caller can prove which region was revealed. */
    internal fun selectedText(): String = textPane.selectedText ?: ""

    /**
     * Test seam: the size the first run is *drawn* at, not the component's font. A zoom has
     * to reach text that was already loaded, and that only happens while the runs carry no
     * size of their own.
     */
    internal fun firstRunSize(): Int =
        StyleConstants.getFontSize(textPane.styledDocument.getCharacterElement(0).attributes)

    private companion object {
        const val HIGHLIGHT_DELAY_MS = 250
        const val MAX_MATCH_MARKS = 2_000
    }
}
