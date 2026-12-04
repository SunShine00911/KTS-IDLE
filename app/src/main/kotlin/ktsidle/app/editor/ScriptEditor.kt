package ktsidle.app.editor

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JPanel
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

        bindKeys()
        // The revealed line is a hint, not a state: the moment the user goes back to editing
        // or moves the mouse over the text, it has served its purpose.
        textPane.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = clearTemporaryMark()
        })
        textPane.addMouseListener(object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) = clearTemporaryMark()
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

    /** Exposed so tests can prove colouring never lands in the undo history. */
    internal fun canUndo(): Boolean = undoManager.canUndo()

    fun cut() = textPane.actionMap.let { it.get(DefaultEditorKit.cutAction)?.actionPerformed(event()) }

    fun copy() = textPane.actionMap.let { it.get(DefaultEditorKit.copyAction)?.actionPerformed(event()) }

    fun paste() = textPane.actionMap.let { it.get(DefaultEditorKit.pasteAction)?.actionPerformed(event()) }

    fun selectAll() = textPane.selectAll()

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
            override fun actionPerformed(e: ActionEvent) =
                textPane.replaceSelection(IndentationPolicy.INDENT_UNIT)
        })

        inputMap.put(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.SHIFT_DOWN_MASK), "ktsidle.outdent")
        textPane.actionMap.put("ktsidle.outdent", object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = outdentCurrentLine()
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

    private fun scrollIntoView(start: Int, end: Int) {
        val rect = runCatching { textPane.modelToView2D(end) }.getOrNull()
            ?: runCatching { textPane.modelToView2D(start) }.getOrNull()
            ?: return
        textPane.scrollRectToVisible(rect.bounds)
    }

    /** Test seam: the document ranges currently carrying an error background. */
    internal fun errorRanges(): List<IntRange> = errorMarks.map { it.range }

    /** Test seam: the document range of the temporary reveal mark, if any. */
    internal fun revealRange(): IntRange? = revealMark?.range

    /** Test seam: 1-based line of the selection start. */
    internal fun selectionLine(): Int =
        textPane.document.defaultRootElement.getElementIndex(textPane.selectionStart) + 1

    /** Test seam: text currently selected, so a caller can prove which region was revealed. */
    internal fun selectedText(): String = textPane.selectedText ?: ""

    private companion object {
        const val HIGHLIGHT_DELAY_MS = 250
    }
}
