package ktsidle.app.repl

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import ktsidle.app.ui.TextBold
import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Font
import java.awt.Toolkit
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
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
import ktsidle.app.ui.Palette
import ktsidle.app.ui.bindKey
import ktsidle.app.ui.dispatchAction
import ktsidle.app.ui.guardClipboardActions
import ktsidle.core.Log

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
class ReplInput(
    private val textSize: TextSize = TextSize(),
    private val textFace: TextFace = TextFace(),
    private val labels: AppText = UiText.current,
    private val textBold: TextBold = TextBold()
) : JPanel(BorderLayout()) {

    /** Called with the submission; return true when it was accepted, false to keep the text. */
    var onSubmit: (String) -> Boolean = { false }

    /**
     * Esc while a script is waiting for input (ADR-0046 §5). Null outside that state, so a
     * stray Esc in the ordinary shell does nothing.
     */
    var onEndInput: (() -> Unit)? = null

    /** True while the line belongs to a script's `readLine()`, not to the shell. */
    private var waiting = false

    /**
     * Ctrl+Space and Ctrl+backslash (tickets v6-02/03), answered by the window. The REPL is
     * an `EditorWindow` in IDLE too (`pyshell.py`), so completion belongs on both surfaces.
     */
    var onCompleteRequested: () -> Unit = {}

    var onCallTipRequested: () -> Unit = {}

    /** Where a clipboard action the system refuses is reported (ADR-0069). */
    internal var onClipboardFailed: (Throwable) -> Unit = { failure ->
        Log.write("[repl] clipboard action failed: ${failure.javaClass.name}: ${failure.message}")
    }

    /** Test seam for the typing-aid controllers. */
    internal fun textComponent(): JTextArea = field

    private val prompt = JLabel(IDLE_PROMPT).apply {
        font = Font(textFace.family, Font.BOLD, textSize.secondary)
        foreground = Palette.LINK
        border = BorderFactory.createEmptyBorder(6, 10, 0, 6)
        verticalAlignment = JLabel.TOP
    }

    private val field = JTextArea().apply {
        font = Font(textFace.family, inputWeight(), textSize.secondary)
        lineWrap = true
        wrapStyleWord = false
        rows = 1
        border = BorderFactory.createEmptyBorder(6, 0, 6, 8)
        // ADR-0056: the text is exposed by AccessibleText; this name is what a reader or a
        // UI test asks for when it wants the shell's input line.
        accessibleContext.accessibleName = labels["repl.inputName"]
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
        background = Palette.SURFACE
        border = BorderFactory.createMatteBorder(1, 0, 0, 0, Palette.RULE)
        prompt.labelFor = field
        add(prompt, BorderLayout.WEST)
        add(scroller, BorderLayout.CENTER)

        field.document.addUndoableEditListener(undo)
        field.guardClipboardActions { onClipboardFailed(it) }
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
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "ktsidle.submit") { submit() }
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "ktsidle.end-input") {
            // Guarded here rather than at the call site: the window always installs a handler,
            // and Esc in the ordinary shell must not end anything.
            if (waiting) onEndInput?.invoke()
        }
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "ktsidle.history-up") { historyUp() }
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "ktsidle.history-down") { historyDown() }
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_SPACE, menuShortcut), "ktsidle.complete") {
            onCompleteRequested()
        }
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SLASH, menuShortcut), "ktsidle.callTip") {
            onCallTipRequested()
        }
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_Z, menuShortcut), "ktsidle.undo") {
            undoEdit()
        }
        field.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_Y, menuShortcut), "ktsidle.redo") {
            redoEdit()
        }

        // The input line is text, so it follows the same size as the output above it
        // (ADR-0043); leaving it at 13 pt would make the prompt look pasted on. Its own wheel
        // zooms too, so the gesture behaves the same wherever the pointer happens to be.
        textSize.onChange { applyTextSize() }
        textFace.onChange { applyTextSize() }
        // ADR-0073: the input line follows the window's bold switch; the prompt stays bold regardless.
        textBold.onChange { applyTextSize() }
        field.addMouseWheelListener { event ->
            if (!event.isControlDown) return@addMouseWheelListener
            event.consume()
            textSize.adjust(if (event.wheelRotation < 0) 1 else -1)
        }
    }

    /** Point size the input is drawn at; the test seam for "did the shell follow". */
    internal fun fontSize(): Int = field.font.size

    /** The family actually on the input line, so a test can see what the shell is drawn in. */
    internal fun fontFamily(): String = field.font.family

    private fun applyTextSize() {
        val size = textSize.secondary
        prompt.font = Font(textFace.family, Font.BOLD, size)
        field.font = Font(textFace.family, inputWeight(), size)
        field.revalidate()
        syncRows()
    }

    /** ADR-0073: the body of the input line takes the shared weight; the prompt is always bold. */
    private fun inputWeight(): Int = if (textBold.enabled) Font.BOLD else Font.PLAIN

    /** Test seam: whether the input line itself is drawn bold. */
    internal fun fontBold(): Boolean = field.font.isBold

    /**
     * Switches the line between "the shell" and "the script is asking" (ADR-0046 §5).
     *
     * The prompt changes to `?` so an echo cannot be mistaken for a shell submission, and the
     * field is enabled even though the run is still going — answering is the whole point.
     * Leaving the state disables it again: the script is still running, and typing a shell
     * fragment now would only be refused a moment later.
     */
    fun setWaiting(waiting: Boolean) {
        this.waiting = waiting
        prompt.text = currentPrompt
        if (waiting) {
            field.isEnabled = true
            field.background = Palette.SURFACE_WAITING
            focusInput()
            syncRows()
        } else {
            field.isEnabled = false
            field.background = Palette.SURFACE_RECESSED
        }
    }

    internal fun isWaiting(): Boolean = waiting

    /** Which prompt the current state calls for; a value, not a question asked per keystroke. */
    private val currentPrompt: String
        get() = when {
            waiting -> INPUT_PROMPT
            continuation != null -> CONTINUATION_PROMPT
            else -> IDLE_PROMPT
        }

    fun submit(text: String = field.text) {
        if (!field.isEnabled) return
        // An empty line is a legitimate answer to `readLine()`, and the only way to send one.
        if (text.isBlank() && !waiting) return
        if (!onSubmit(text)) return
        // A shell line is cleared by settle() once the core has answered; an answer to a
        // script is done the moment it is handed over.
        if (waiting) field.text = ""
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
            prompt.text = currentPrompt
            setInput(submitted)
        } else {
            continuation = null
            prompt.text = currentPrompt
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
        field.background = if (enabled) Color.WHITE else Palette.SURFACE_RECESSED
    }

    fun focusInput() = field.requestFocusInWindow()

    /** Edit-menu undo while the keyboard is in the shell input, not in the editor. */
    fun undoEdit() {
        if (undo.canUndo()) undo.undo()
    }

    /** Edit-menu redo while the keyboard is in the shell input, not in the editor. */
    fun redoEdit() {
        if (undo.canRedo()) undo.redo()
    }

    /** Test seam: goes through the same action a real Enter key would. */
    internal fun pressEnter() = runAction(field, "ktsidle.submit")

    /** Test seam: the Esc that ends a waiting script's input, as a key press would. */
    internal fun pressEscape() = runAction(field, "ktsidle.end-input")

    internal fun pressShiftEnter() {
        val key = KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK)
        val name = field.inputMap.get(key) as? String ?: DefaultEditorKit.insertBreakAction
        field.actionMap.get(name)?.actionPerformed(ActionEvent(field, ActionEvent.ACTION_PERFORMED, name))
    }

    internal fun historyUp() {
        // Inside a multi-line buffer ↑ walks the caret until it reaches the first line;
        // history only takes over at the boundary (ticket 03).
        if (field.text.contains('\n') && !onFirstLine()) {
            caretUp(field.text, field.caretPosition)?.let { field.caretPosition = it }
            return
        }
        history.previous(field.text)?.let(::setInput)
    }

    internal fun historyDown() {
        if (field.text.contains('\n') && !onLastLine()) {
            caretDown(field.text, field.caretPosition)?.let { field.caretPosition = it }
            return
        }
        history.next()?.let(::setInput)
    }

    // ---- internals ----------------------------------------------------------

    private fun onFirstLine(): Boolean = field.text.lastIndexOf('\n', field.caretPosition - 1) < 0

    private fun onLastLine(): Boolean = field.text.indexOf('\n', field.caretPosition) < 0

    /** 1 row for an empty line, growing with the text, capped so the console keeps its height. */
    private fun syncRows() {
        val rows = visualRows().coerceIn(1, MAX_ROWS)
        if (rows == field.rows) return
        field.rows = rows
        scroller.preferredSize = Dimension(0, rows * rowHeight(field) + VERTICAL_PADDING)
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

    private val menuShortcut: Int get() = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx

    private companion object {
        const val IDLE_PROMPT = ">>>"
        const val CONTINUATION_PROMPT = "..."
        /** Prompt while a script is blocked on input: not a shell line, and not `...`. */
        const val INPUT_PROMPT = "?"
        const val MAX_ROWS = 8
        const val VERTICAL_PADDING = 14
    }
}

private fun rowHeight(field: JTextArea): Int = field.getFontMetrics(field.font)?.height ?: 16

private fun runAction(target: JTextArea, actionName: String) {
    dispatchAction(
        target.actionMap,
        actionName,
        actionName,
        ActionEvent(target, ActionEvent.ACTION_PERFORMED, actionName)
    )
}

/**
 * Where the caret lands when ↑ is pressed inside a multi-line buffer, or null when there is
 * no line above. Computed on the string rather than delegated to the editor kit's `caret-up`
 * action: that action walks the rendered view hierarchy, which does not exist until the
 * component is on screen, so it throws in a headless test and is one more thing that behaves
 * differently under the acceptance run than in the window.
 */
private fun caretUp(text: String, caret: Int): Int? {
    val lineStart = text.lastIndexOf('\n', caret - 1) + 1
    if (lineStart == 0) return null
    val column = caret - lineStart
    val previousStart = text.lastIndexOf('\n', lineStart - 2) + 1
    return (previousStart + column).coerceAtMost(lineStart - 1)
}

/** The ↓ counterpart: same column on the next line, or null on the last one. */
private fun caretDown(text: String, caret: Int): Int? {
    val lineEnd = text.indexOf('\n', caret)
    if (lineEnd < 0) return null
    val lineStart = text.lastIndexOf('\n', caret - 1) + 1
    val column = caret - lineStart
    val nextStart = lineEnd + 1
    if (nextStart > text.length) return null
    val nextEnd = text.indexOf('\n', nextStart).let { if (it < 0) text.length else it }
    return (nextStart + column).coerceAtMost(nextEnd)
}
