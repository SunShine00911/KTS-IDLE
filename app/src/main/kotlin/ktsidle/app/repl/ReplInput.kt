package ktsidle.app.repl

import ktsidle.app.ui.TextSize
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextArea
import javax.swing.KeyStroke
import javax.swing.ScrollPaneConstants
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.DefaultEditorKit
import javax.swing.undo.UndoManager

/**
 * The `>>>` line at the foot of the console (ADR-0019): Enter submits, Shift+Enter inserts a
 * line break, ↑/↓ walk the prefix-filtered submission history. The console text stays read-only.
 *
 * ## Why submission is two-phase
 *
 * Whether a fragment is complete is only known after the core compiles it (ticket 03), and
 * that answer arrives asynchronously. So [submit] hands the text over and leaves it visible;
 * [settle] then either clears the line (complete) or turns the prompt into `...` and keeps it
 * (incomplete). Clearing eagerly would blank the line for the whole first compile — 3.8 s on
 * a cold execution process — and then put the text back, which looks like a glitch.
 */
class ReplInput(private val textSize: TextSize = TextSize()) : JPanel(BorderLayout()) {

    /** Called with the submission; return true when it was accepted, false to keep the text. */
    var onSubmit: (String) -> Boolean = { false }

    private val prompt = JLabel(IDLE_PROMPT).apply {
        font = Font(Font.MONOSPACED, Font.BOLD, textSize.secondary)
        foreground = Color(0x1565C0)
        border = BorderFactory.createEmptyBorder(6, 10, 0, 6)
        verticalAlignment = JLabel.TOP
    }

    private val field = JTextArea().apply {
        font = Font(Font.MONOSPACED, Font.PLAIN, textSize.secondary)
        lineWrap = true
        wrapStyleWord = false
        rows = 1
        border = BorderFactory.createEmptyBorder(6, 0, 6, 8)
    }

    private val scroller = JScrollPane(field).apply {
        border = null
        viewportBorder = null
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
        verticalScrollBarPolicy = ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED
    }

    private val history = SubmissionHistory()
    private val undo = UndoManager()

    /** Text already accepted but not yet known to be complete. */
    private var continuation: String? = null

    init {
        isOpaque = true
        background = Color(0xFBFBFB)
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, Color(0xE0E0E0))
        add(prompt, BorderLayout.WEST)
        add(scroller, BorderLayout.CENTER)

        field.document.addUndoableEditListener(undo)
        field.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = syncRows()
            override fun removeUpdate(e: DocumentEvent) = syncRows()
            override fun changedUpdate(e: DocumentEvent) = syncRows()
        })

        // Enter is remapped, so Shift+Enter has to keep the break explicitly: making the
        // binding visible here beats relying on KEY_TYPED falling through to the default.
        field.inputMap.put(
            KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK),
            DefaultEditorKit.insertBreakAction
        )
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "ktsidle.submit") { submit() }
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "ktsidle.history-up") { historyUp() }
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "ktsidle.history-down") { historyDown() }
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_Z, menuShortcut), "ktsidle.undo") {
            if (undo.canUndo()) undo.undo()
        }
        bind(field, KeyStroke.getKeyStroke(KeyEvent.VK_Y, menuShortcut), "ktsidle.redo") {
            if (undo.canRedo()) undo.redo()
        }

        // The input line is text, so it follows the same size as the output above it
        // (ADR-0043); leaving it at 13 pt would make the prompt look pasted on. Its own wheel
        // zooms too, so the gesture behaves the same wherever the pointer happens to be.
        textSize.onChange { applyTextSize() }
        field.addMouseWheelListener { event ->
            if (!event.isControlDown) return@addMouseWheelListener
            event.consume()
            textSize.adjust(if (event.wheelRotation < 0) 1 else -1)
        }
    }

    /** Point size the input is drawn at; the test seam for "did the shell follow". */
    internal fun fontSize(): Int = field.font.size

    private fun applyTextSize() {
        val size = textSize.secondary
        prompt.font = Font(Font.MONOSPACED, Font.BOLD, size)
        field.font = Font(Font.MONOSPACED, Font.PLAIN, size)
        field.revalidate()
        syncRows()
    }

    fun submit(text: String = field.text) {
        if (!field.isEnabled) return
        if (text.isBlank()) return
        if (!onSubmit(text)) return
        // Deliberately not cleared: settle() decides once the core has answered.
    }

    /**
     * Called once the core has answered a submission.
     *
     * @param submitted the exact text that was handed to the core.
     * @param incomplete true when the compiler asked for more input.
     */
    fun settle(submitted: String, incomplete: Boolean) {
        if (incomplete) {
            continuation = submitted
            prompt.text = CONTINUATION_PROMPT
            setInput(submitted)
        } else {
            continuation = null
            prompt.text = IDLE_PROMPT
            field.text = ""
            history.record(submitted)
        }
    }

    internal fun setInput(text: String) {
        field.text = text
        field.caretPosition = text.length
    }

    internal fun inputText(): String = field.text

    internal fun promptText(): String = prompt.text

    internal fun visibleRows(): Int = field.rows

    internal fun caretPosition(): Int = field.caretPosition

    internal fun setCaret(position: Int) {
        field.caretPosition = position.coerceIn(0, field.text.length)
    }

    /** Echo prefix for the next submission: `>>> ` normally, `... ` inside a continuation. */
    internal fun echoPrompt(): String = prompt.text + " "

    /**
     * The part of [full] that has not been echoed yet. Inside a continuation the line already
     * carries the earlier fragment, so only the newly typed part belongs after `...`.
     */
    internal fun echoText(full: String): String {
        val base = continuation ?: return full
        if (!full.startsWith(base)) return full
        return full.removePrefix(base).removePrefix("\n")
    }

    fun setInputEnabled(enabled: Boolean) {
        field.isEnabled = enabled
        field.background = if (enabled) Color.WHITE else Color(0xF2F2F2)
    }

    fun focusInput() = field.requestFocusInWindow()

    /** Test seam: goes through the same action a real Enter key would. */
    internal fun pressEnter() = run(field, "ktsidle.submit")

    internal fun pressShiftEnter() {
        val key = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK)
        val name = field.inputMap.get(key) as? String ?: DefaultEditorKit.insertBreakAction
        field.actionMap.get(name)?.actionPerformed(ActionEvent(field, ActionEvent.ACTION_PERFORMED, name))
    }

    internal fun historyUp() {
        // Inside a multi-line buffer ↑ walks the caret until it reaches the first line;
        // history only takes over at the boundary (ticket 03).
        if (field.text.contains('\n') && !onFirstLine()) {
            moveCaretUp()
            return
        }
        history.previous(field.text)?.let(::setInput)
    }

    internal fun historyDown() {
        if (field.text.contains('\n') && !onLastLine()) {
            moveCaretDown()
            return
        }
        history.next()?.let(::setInput)
    }

    // ---- internals ----------------------------------------------------------

    private fun onFirstLine(): Boolean = field.text.lastIndexOf('\n', field.caretPosition - 1) < 0

    private fun onLastLine(): Boolean = field.text.indexOf('\n', field.caretPosition) < 0

    /**
     * Caret movement is computed on the string rather than delegated to the editor kit's
     * `caret-up` action: that action walks the rendered view hierarchy, which does not exist
     * until the component is on screen, so it throws in a headless test and is one more thing
     * that behaves differently under the acceptance run than in the window.
     */
    private fun moveCaretUp() {
        val text = field.text
        val caret = field.caretPosition
        val lineStart = text.lastIndexOf('\n', caret - 1) + 1
        if (lineStart == 0) return
        val column = caret - lineStart
        val previousStart = text.lastIndexOf('\n', lineStart - 2) + 1
        val previousEnd = lineStart - 1
        field.caretPosition = (previousStart + column).coerceAtMost(previousEnd)
    }

    private fun moveCaretDown() {
        val text = field.text
        val caret = field.caretPosition
        val lineEnd = text.indexOf('\n', caret)
        if (lineEnd < 0) return
        val lineStart = text.lastIndexOf('\n', caret - 1) + 1
        val column = caret - lineStart
        val nextStart = lineEnd + 1
        if (nextStart > text.length) return
        val nextEnd = text.indexOf('\n', nextStart).let { if (it < 0) text.length else it }
        field.caretPosition = (nextStart + column).coerceAtMost(nextEnd)
    }

    /** 1 row for an empty line, growing with the text, capped so the console keeps its height. */
    private fun syncRows() {
        val rows = visualRows().coerceIn(1, MAX_ROWS)
        if (rows == field.rows) return
        field.rows = rows
        scroller.preferredSize = Dimension(0, rows * rowHeight() + VERTICAL_PADDING)
        revalidate()
        repaint()
    }

    /**
     * Rows of *rendered* text, not logical lines: the area wraps, so one long expression is
     * several rows on screen and the input has to grow for it too. Without a width (headless
     * tests, first layout) the logical line count is the best available answer.
     */
    private fun visualRows(): Int {
        val text = field.text
        val logical = text.count { it == '\n' } + 1
        val usable = field.width - field.insets.left - field.insets.right
        val charWidth = field.getFontMetrics(field.font)?.charWidth('M') ?: 0
        if (usable <= 0 || charWidth <= 0) return logical
        val perRow = (usable / charWidth).coerceAtLeast(1)
        return text.split('\n').sumOf { line -> ((line.length + perRow - 1) / perRow).coerceAtLeast(1) }
    }

    private fun rowHeight(): Int = field.getFontMetrics(field.font)?.height ?: 16

    private fun run(target: JTextArea, actionName: String) {
        target.actionMap.get(actionName)?.actionPerformed(ActionEvent(target, ActionEvent.ACTION_PERFORMED, actionName))
    }

    private fun bind(target: JTextArea, key: KeyStroke, name: String, body: () -> Unit) {
        target.inputMap.put(key, name)
        target.actionMap.put(name, object : AbstractAction() {
            override fun actionPerformed(e: ActionEvent) = body()
        })
    }

    private val menuShortcut: Int get() = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx

    private companion object {
        const val IDLE_PROMPT = ">>>"
        const val CONTINUATION_PROMPT = "..."
        const val MAX_ROWS = 8
        const val VERTICAL_PADDING = 14
    }
}
