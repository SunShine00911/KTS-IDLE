package ktsidle.app.editor

import java.awt.BorderLayout
import java.awt.Color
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
import javax.swing.JTextPane
import javax.swing.KeyStroke
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.event.UndoableEditListener
import javax.swing.text.BadLocationException
import javax.swing.text.DefaultEditorKit
import javax.swing.text.DefaultHighlighter
import javax.swing.text.Element
import javax.swing.undo.AbstractUndoableEdit
import javax.swing.undo.UndoManager
import ktsidle.core.ScriptDiagnostic

/**
 * The script editor pane: syntax highlighting, auto-indent, line numbers and undo.
 * Deliberately dumb about files and execution — those live in the panel and the run
 * controller (ADR-0007).
 */
class ScriptEditor : JPanel(BorderLayout()) {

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
        font = Font(Font.MONOSPACED, Font.PLAIN, 14)
        background = java.awt.Color(0xFDFDFD)
        caretColor = java.awt.Color(0x1F1F1F)
        border = BorderFactory.createEmptyBorder(6, 6, 6, 6)
    }

    private val scrollPane = JScrollPane(textPane)
    private val gutter = LineNumberGutter(textPane)
    private val highlighter = KotlinHighlighter()
    private val undoManager = UndoManager()
    private val undoListener = UndoableEditListener { undoManager.addEdit(it.edit) }
    private val highlightTimer = Timer(HIGHLIGHT_DELAY_MS) { highlight() }

    /** Background of a line a diagnostic points at, and of the line revealed by a click. */
    private val errorPainter = DefaultHighlighter.DefaultHighlightPainter(Color(0xFF, 0xE5, 0xE9))
    private val revealPainter = DefaultHighlighter.DefaultHighlightPainter(Color(0xFF, 0xCD, 0xD2))

    /** Every match of the current search (ticket 05); separate from error marks. */
    private val matchPainter = DefaultHighlighter.DefaultHighlightPainter(Color(0xFF, 0xF2, 0xB0))
    private val matchMarks = mutableListOf<Mark>()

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

    private var fontSizeValue = DEFAULT_FONT_SIZE

    /** Current point size; Ctrl+wheel changes it, the gutter follows (ticket 11). */
    val fontSize: Int get() = fontSizeValue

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
        add(scrollPane, BorderLayout.CENTER)

        textPane.document.addUndoableEditListener(undoListener)
        textPane.document.addDocumentListener(object : DocumentListener {
            // changedUpdate is fired by our own colouring; only real text edits count.
            override fun insertUpdate(e: DocumentEvent) = onTextEdited()
            override fun removeUpdate(e: DocumentEvent) = onTextEdited()
            override fun changedUpdate(e: DocumentEvent) = Unit
        })

        textPane.addCaretListener { onCaretMoved(caretLine(), caretColumn()) }
        installContextMenu()
        installZoom()
        bindKeys()
        // The revealed line is a hint, not a state: the moment the user goes back to editing
        // or moves the mouse over the text, it has served its purpose.
        textPane.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = clearTemporaryMark()
        })
        textPane.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                clearTemporaryMark()
                if (e.isPopupTrigger) moveCaretTo(e)
            }

            // Windows reports the trigger on press, macOS/Linux on release; handling both is
            // cheaper than remembering which platform this build runs on.
            override fun mouseReleased(e: MouseEvent) {
                if (e.isPopupTrigger) moveCaretTo(e)
            }
        })
        highlight()
    }

    fun text(): String = textPane.text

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
        textPane.caretPosition = 0
        clearErrorMarks()
        clearTemporaryMark()
        highlight()
    }

    fun focus() = textPane.requestFocusInWindow()

    fun hasFocusInEditor(): Boolean = textPane.hasFocus()

    fun undo() = if (undoManager.canUndo()) undoManager.undo() else Unit

    fun redo() = if (undoManager.canRedo()) undoManager.redo() else Unit

    /**
     * Inserts at the caret as a real document edit, so it lands in the undo history.
     *
     * A seam for tests that need "the user typed something" without a keyboard: [setText]
     * deliberately discards the history, which makes it useless for undo assertions.
     */
    internal fun type(text: String) {
        val document = textPane.document
        try {
            document.insertString(textPane.caretPosition, text, null)
            textPane.caretPosition += text.length
        } catch (outside: BadLocationException) {
            throw IllegalStateException("caret ${textPane.caretPosition} is outside the document", outside)
        }
    }

    // ---- search and region editing (ticket 05) -----------------------------

    fun lineCount(): Int = textPane.document.defaultRootElement.elementCount

    fun caretOffset(): Int = textPane.caretPosition

    /** Reveals 1-based [line] and reports whether it exists; the find bar relies on both. */
    fun goToLine(line: Int, column: Int? = null): Boolean {
        if (line < 1 || line > lineCount()) return false
        reveal(line, column)
        return true
    }

    fun findMatches(query: String, options: Search.Options): List<IntRange> =
        Search.findAll(text(), query, options)

    /** Paints every match; marks live in the highlighter, never in the document. */
    fun showMatches(ranges: List<IntRange>) {
        clearMatchMarks()
        ranges.forEach { range ->
            val tag = textPane.highlighter.addHighlight(range.first, range.last + 1, matchPainter)
            matchMarks += Mark(tag, range.first until range.last + 1)
        }
    }

    fun select(range: IntRange) {
        textPane.select(range.first, range.last + 1)
        scrollIntoView(range.first, range.last + 1)
    }

    fun replace(range: IntRange, replacement: String) {
        val document = textPane.document
        try {
            document.remove(range.first, range.last + 1 - range.first)
            document.insertString(range.first, replacement, null)
        } catch (outside: BadLocationException) {
            throw IllegalStateException("match $range is outside the document", outside)
        }
    }

    /**
     * Replaces every match in one step (ticket 05). Doing it as N separate edits would make
     * `Ctrl+Z` walk back N times, which is not what undoing "replace all" means.
     */
    fun replaceAll(ranges: List<IntRange>, replacement: String, label: String = "全部替换"): Int {
        if (ranges.isEmpty()) return 0
        var updated = text()
        ranges.sortedByDescending { it.first }.forEach { range ->
            updated = updated.replaceRange(range.first, range.last + 1, replacement)
        }
        applyTextEdit(updated, label)
        return ranges.size
    }

    fun toggleComment(): Boolean = applyLineEdit("注释") { start, end ->
        LineEdits.toggleComment(text(), start, end)
    }

    fun indentSelection(): Boolean = applyLineEdit("缩进") { start, end ->
        LineEdits.indent(text(), start, end)
    }

    fun outdentSelection(): Boolean = applyLineEdit("反缩进") { start, end ->
        LineEdits.outdent(text(), start, end)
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
        applyTextEdit(LineEdits.trimTrailingWhitespace(text()), "去除行尾空白")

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
        val document = textPane.document
        val caret = textPane.caretPosition.coerceAtMost(newText.length)
        document.removeUndoableEditListener(undoListener)
        try {
            document.remove(0, document.length)
            document.insertString(0, newText, null)
        } catch (outside: BadLocationException) {
            // The document was already empty: nothing to replace.
        } finally {
            document.addUndoableEditListener(undoListener)
        }
        textPane.caretPosition = caret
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
     * The gutter follows: its font is derived from the editor's, so leaving it behind would
     * keep the numbers at the old size while the lines they label grew — and since the y of
     * each number comes from the text view, the labels would stay aligned but look wrong.
     *
     * Returns the size actually applied, so the caller can tell a clamped no-op from a step.
     */
    fun adjustFontSize(delta: Int): Int {
        val next = (fontSizeValue + delta).coerceIn(MIN_FONT_SIZE, MAX_FONT_SIZE)
        if (next == fontSizeValue) return fontSizeValue
        fontSizeValue = next
        textPane.font = Font(Font.MONOSPACED, Font.PLAIN, next)
        gutter.followFont(textPane.font)
        textPane.revalidate()
        textPane.repaint()
        return next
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
        contextMenu.add(forward(DefaultEditorKit.cutAction, "剪切"))
        contextMenu.add(forward(DefaultEditorKit.copyAction, "复制"))
        contextMenu.add(forward(DefaultEditorKit.pasteAction, "粘贴"))
        contextMenu.addSeparator()
        contextMenu.add(JMenuItem("转到行…").apply { addActionListener { onGoToLine() } })
        textPane.componentPopupMenu = contextMenu
    }

    /**
     * Ctrl+wheel zooms. Swing does not move the caret to a right-click by itself, so Paste
     * from the context menu would otherwise insert at wherever the caret happened to be —
     * the one thing users notice immediately about a hand-rolled menu.
     */
    private fun moveCaretTo(e: MouseEvent) {
        val offset = textPane.viewToModel2D(e.point)
        if (offset >= 0) textPane.caretPosition = offset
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
                val indent = IndentationPolicy.indentAfterNewline(textPane.text, textPane.caretPosition)
                textPane.replaceSelection("\n$indent")
            }
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), "ktsidle.indent")
        textPane.actionMap.put("ktsidle.indent", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                // A selection indents every line it touches; a bare caret inserts spaces.
                if (textPane.selectionStart != textPane.selectionEnd) indentSelection()
                else textPane.replaceSelection(IndentationPolicy.INDENT_UNIT)
            }
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK), "ktsidle.outdent")
        textPane.actionMap.put("ktsidle.outdent", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) {
                if (textPane.selectionStart != textPane.selectionEnd) outdentSelection()
                else outdentCurrentLine()
            }
        })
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
        val removable = line.take(IndentationPolicy.INDENT_UNIT.length).count { it == ' ' }
        if (removable == 0) return
        try {
            document.remove(lineStart, removable)
        } catch (_: BadLocationException) {
            // Nothing to remove after all.
        }
    }

    private fun event() = ActionEvent(this, ActionEvent.ACTION_PERFORMED, "")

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
    private fun contentEnd(document: javax.swing.text.Document, element: Element): Int {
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

    /** Removes the temporary reveal mark; error marks are kept until the next run. */
    internal fun clearTemporaryMark() {
        val mark = revealMark ?: return
        revealMark = null
        runCatching { textPane.highlighter.removeHighlight(mark.tag) }
    }

    private fun clearErrorMarks() {
        errorMarks.forEach { mark -> runCatching { textPane.highlighter.removeHighlight(mark.tag) } }
        errorMarks.clear()
    }

    private fun clearMatchMarks() {
        matchMarks.forEach { mark -> runCatching { textPane.highlighter.removeHighlight(mark.tag) } }
        matchMarks.clear()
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

    private companion object {
        const val HIGHLIGHT_DELAY_MS = 250

        /** Matches the font chosen in the constructor, so the first Ctrl+wheel step is a step. */
        const val DEFAULT_FONT_SIZE = 14

        /** Small enough to fit a lot of code, large enough that a step is still readable. */
        const val MIN_FONT_SIZE = 8
        const val MAX_FONT_SIZE = 40
    }
}
