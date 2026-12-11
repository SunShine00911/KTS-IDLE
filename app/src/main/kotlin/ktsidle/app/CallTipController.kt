package ktsidle.app

import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import javax.swing.AbstractAction
import javax.swing.KeyStroke
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.JTextComponent
import ktsidle.app.editor.CompletionText

/**
 * Shows one signature under the line being typed (ticket v6-03).
 *
 * Triggers mirror IDLE's `calltip.py`: Ctrl+backslash forces the tip, `(` starts the same
 * 2000 ms timer completion uses, `,` refreshes, `)`/Esc/leaving the line/starting a run
 * closes it. The answer is a formatted string from the core — this class never inspects
 * parameters, so there is exactly one formatter.
 *
 * It and the completion popup are mutually exclusive: both are `JWindow`s at the caret, and
 * stacking them would hide one behind the other.
 */
internal class CallTipController(
    private val field: JTextComponent,
    private val canRequest: () -> Boolean,
    private val request: (String, (String?) -> Unit) -> Unit,
    private val view: CallTipView = SwingCallTipView(),
    private val autoDelayMs: Int = AUTO_DELAY_MS,
    /** Called when the tip is about to appear: the completion popup must step aside. */
    private val onOpen: () -> Unit = {}
) {

    var isShowing: Boolean = false
        private set

    /** The formatted signature on screen, or null while closed. */
    var shown: String? = null
        private set

    private var pending: Pending? = null
    private var expectedCaret = -1
    private var expectedLine = -1
    private var suppressEdits = false
    private var savedEscape: Any? = null

    private val timer = Timer(autoDelayMs) { askForCaret() }.apply { isRepeats = false }

    private data class Pending(val callee: String, val caret: Int, val line: Int)

    init {
        field.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = onInserted(event)
            override fun removeUpdate(event: DocumentEvent) = close()
            override fun changedUpdate(event: DocumentEvent) = Unit
        })
        field.addCaretListener { onCaretMoved() }
    }

    /** Ctrl+backslash: ask again, even if no timer is running (IDLE's force-open). */
    fun forceOpen() {
        timer.stop()
        val callee = CompletionText.calleeAt(field.text, field.caretPosition) ?: return
        ask(callee, field.caretPosition)
    }

    fun close() {
        timer.stop()
        pending = null
        if (!isShowing && shown == null) return
        isShowing = false
        shown = null
        restoreEscape()
        view.hide()
    }

    private fun onInserted(event: DocumentEvent) {
        if (suppressEdits) return
        val typed = runCatching { event.document.getText(event.offset, event.length) }.getOrNull().orEmpty()
        val caretAfter = event.offset + event.length
        expectedCaret = caretAfter
        when {
            typed.endsWith("(") -> {
                close()
                timer.start()
            }
            typed.endsWith(")") -> close()
            // The parameter position changed; the signature itself is still the answer, so
            // re-ask instead of closing. A later version may highlight the current argument.
            typed.endsWith(",") && isShowing -> refresh(caretAfter)
            else -> if (!isShowing) timer.stop()
        }
    }

    private fun refresh(caretAfter: Int) {
        val callee = pending?.callee ?: return
        ask(callee, caretAfter)
    }

    private fun onCaretMoved() {
        if (isShowing && lineOf(field.text, field.caretPosition) != expectedLine) {
            close()
            return
        }
        if (field.caretPosition != expectedCaret) timer.stop()
    }

    private fun askForCaret() {
        val callee = CompletionText.calleeAt(field.text, field.caretPosition) ?: return
        ask(callee, field.caretPosition)
    }

    private fun ask(callee: String, caret: Int) {
        if (!canRequest()) return
        pending = Pending(callee, caret, lineOf(field.text, caret))
        request(callee) { tip -> runOnEdt { accept(callee, caret, tip) } }
    }

    private fun accept(callee: String, caret: Int, tip: String?) {
        val expected = pending ?: return
        if (expected.callee != callee || expected.caret != caret) return
        if (field.caretPosition != caret) return
        if (tip.isNullOrBlank()) {
            close()
            return
        }
        onOpen()
        isShowing = true
        shown = tip
        expectedCaret = caret
        expectedLine = lineOf(field.text, caret)
        installEscape()
        view.show(field, caret, tip)
    }

    /** Esc closes the tip; while it is open, the key must not also clear a selection. */
    private fun installEscape() {
        if (savedEscape != null) return
        val key = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)
        savedEscape = field.inputMap.get(key) ?: NOTHING
        field.inputMap.put(key, ESCAPE)
        field.actionMap.put(ESCAPE, object : AbstractAction() {
            override fun actionPerformed(event: ActionEvent) = close()
        })
    }

    private fun restoreEscape() {
        val saved = savedEscape ?: return
        val key = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)
        if (saved === NOTHING) field.inputMap.remove(key) else field.inputMap.put(key, saved)
        field.actionMap.remove(ESCAPE)
        savedEscape = null
    }

    private fun lineOf(text: String, offset: Int): Int =
        text.take(offset.coerceIn(0, text.length)).count { it == '\n' }

    private companion object {
        const val AUTO_DELAY_MS = 2000
        const val ESCAPE = "ktsidle.calltip.escape"
        /** Distinguishes "the key had no binding" from "the binding was this object". */
        val NOTHING = Any()
    }
}
