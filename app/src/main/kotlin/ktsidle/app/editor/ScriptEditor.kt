package ktsidle.app.editor

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Font
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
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
import javax.swing.undo.UndoManager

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
        highlight()
    }

    fun text(): String = textPane.text

    fun setText(source: String) {
        textPane.text = source
        undoManager.discardAllEdits()
        textPane.caretPosition = 0
        highlight()
    }

    fun focus() = textPane.requestFocusInWindow()

    fun hasFocusInEditor(): Boolean = textPane.hasFocus()

    fun undo() = if (undoManager.canUndo()) undoManager.undo() else Unit

    fun redo() = if (undoManager.canRedo()) undoManager.redo() else Unit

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

    private companion object {
        const val HIGHLIGHT_DELAY_MS = 250
    }
}
