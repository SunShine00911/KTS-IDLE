package ktsidle.app

import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyEvent
import javax.swing.KeyStroke
import javax.swing.Timer
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.text.JTextComponent
import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import ktsidle.app.editor.Candidates
import ktsidle.app.editor.CompletionAt
import ktsidle.app.editor.CompletionText
import ktsidle.app.editor.KotlinSyntax
import ktsidle.app.ui.bindKey

/**
 * Drives one completion popup for one text surface (ticket v6-02).
 *
 * Two triggers share the same request path: Ctrl+Space asks for whatever the caret is in,
 * and a `.` starts a 2000 ms timer (IDLE's `popupwait`). The answer arrives off the event
 * thread — [request] must not block it — and is only shown if the caret and the qualifier
 * still match the moment it was asked for; a late list at the wrong place is worse than no
 * list at all.
 *
 * Headless tests use a recording [CompletionView]: the `JWindow` is never constructed, so
 * the cases assert the controller's decisions and what Enter inserts, not pixels.
 */
internal class CompletionController(
    private val field: JTextComponent,
    private val canRequest: () -> Boolean,
    private val request: (String, (List<String>) -> Unit) -> Unit,
    private val keywords: () -> Set<String> = { KotlinSyntax.KEYWORDS },
    labels: AppText = UiText.current,
    private val view: CompletionView = SwingCompletionView(labels),
    private val autoDelayMs: Int = AUTO_DELAY_MS,
    /** Called when this popup is about to appear: the other typing aid must step aside. */
    private val onOpen: () -> Unit = {},
    /**
     * Optional owner-provided atomic replacement for the chosen candidate (start, length,
     * text). A script editor passes this so completion is one recorded undo step instead of
     * raw document edits; a plain text component falls back to direct document surgery.
     */
    private val replaceRange: ((Int, Int, String) -> Unit)? = null
) {

    /** True while the candidate list is on screen. */
    var isOpen: Boolean = false
        private set

    /** What the popup shows, in order; empty when closed. */
    var shown: List<String> = emptyList()
        private set

    private var selected = 0
    private var pending: CompletionAt? = null
    private var expectedCaret = -1
    private var suppressEdits = false
    private var savedKeys: List<SavedKey> = emptyList()

    private val timer = Timer(autoDelayMs) { askForCaret() }.apply { isRepeats = false }

    private data class SavedKey(val key: KeyStroke, val inputName: Any?, val actionName: String)

    init {
        view.onSelect = { index -> select(index) }
        view.onPick = { index -> commit(index) }
        field.document.addDocumentListener(object : DocumentListener {
            override fun insertUpdate(event: DocumentEvent) = onInserted(event)
            override fun removeUpdate(event: DocumentEvent) = onRemoved()
            override fun changedUpdate(event: DocumentEvent) = Unit
        })
        field.addCaretListener { onCaretMoved() }
        field.addFocusListener(object : FocusAdapter() {
            override fun focusLost(event: FocusEvent) = close()
        })
    }

    /** Ctrl+Space: always a list, even for a single candidate (Q2 chose (b)). */
    fun forceOpen() {
        timer.stop()
        val at = CompletionText.completionAt(field.text, field.caretPosition) ?: return
        ask(at, force = true)
    }

    /** Esc, a finished insertion, a run, or a tab switch. */
    fun close() {
        timer.stop()
        pending = null
        isOpen = false
        shown = emptyList()
        restoreKeys()
        view.hide()
    }

    /** Double-click or Enter on [index]. */
    fun commit(index: Int) {
        if (!isOpen) return
        val at = pending ?: return
        val candidate = shown.getOrNull(index) ?: return
        insert(candidate, at)
    }

    /** Test seam: which row is highlighted. */
    internal fun selectedIndex(): Int = selected

    private fun onInserted(event: DocumentEvent) {
        if (suppressEdits) return
        val typed = runCatching { event.document.getText(event.offset, event.length) }.getOrNull().orEmpty()
        val caretAfter = event.offset + event.length
        expectedCaret = caretAfter
        val wasOpen = isOpen
        if (wasOpen) {
            close()
            // Typing narrower while the list is open re-asks immediately; only the dot has
            // to wait, because members are not known until the receiver is finished.
            // A separator (space, parenthesis, comma…) ends the identifier instead: an empty
            // query there would resolve to the whole root namespace and pop the list back up
            // with every keyword (ADR-0069).
            val continuesIdentifier = typed.isNotEmpty() && typed.all { it.isLetterOrDigit() || it == '_' }
            if (continuesIdentifier) {
                CompletionText.completionAt(field.text, caretAfter)?.let { ask(it, force = true) }
            }
        } else {
            timer.stop()
        }
        if (typed.endsWith(".")) {
            expectedCaret = caretAfter
            timer.start()
        }
    }

    private fun onRemoved() {
        if (suppressEdits) return
        close()
    }

    private fun onCaretMoved() {
        if (field.caretPosition == expectedCaret) return
        timer.stop()
        if (isOpen) close()
    }

    private fun askForCaret() {
        val at = CompletionText.completionAt(field.text, field.caretPosition) ?: return
        ask(at, force = false)
    }

    private fun ask(at: CompletionAt, force: Boolean) {
        if (!canRequest()) return
        pending = at
        request(at.qualifier) { names -> runOnEdt { accept(at, names, force) } }
    }

    private fun accept(at: CompletionAt, names: List<String>, force: Boolean) {
        // A second request may have been sent while this one was in flight; only the newest
        // answer may paint. The caret check covers the same race from the user's side.
        if (pending !== at) return
        if (!stillAt(at)) return
        val merged = Candidates.merge(names, keywords(), at.prefix)
        if (merged.isEmpty()) {
            close()
            return
        }
        // Q2 (b): an automatic popup with exactly one answer *is* the answer; Ctrl+Space is
        // "show me what there is", so it keeps the list even for one row.
        if (!force && merged.size == 1) {
            insert(merged.single(), at)
            return
        }
        onOpen()
        pending = at
        selected = 0
        expectedCaret = at.caret
        installKeys()
        isOpen = true
        shown = merged
        view.show(field, at.caret, merged, selected)
    }

    /** The caret and the identifier around it must still be the ones the request was about. */
    private fun stillAt(at: CompletionAt): Boolean {
        val current = CompletionText.completionAt(field.text, field.caretPosition) ?: return false
        return current.caret == at.caret && current.qualifier == at.qualifier &&
            current.prefix == at.prefix && current.start == at.start
    }

    private fun insert(candidate: String, at: CompletionAt) {
        close()
        suppressEdits = true
        try {
            val length = at.caret - at.start
            val replace = replaceRange
            if (replace != null) {
                replace(at.start, length, candidate)
            } else {
                val document = field.document
                if (length > 0) document.remove(at.start, length)
                document.insertString(at.start, candidate, null)
            }
            field.caretPosition = at.start + candidate.length
        } finally {
            suppressEdits = false
        }
        expectedCaret = field.caretPosition
    }

    private fun select(index: Int) {
        if (!isOpen || shown.isEmpty()) return
        selected = index.coerceIn(0, shown.lastIndex)
    }

    // ---- key grab while the list is open ------------------------------------

    private fun installKeys() {
        if (savedKeys.isNotEmpty()) return
        savedKeys = bindings.map { (key, name) ->
            val inputName = field.inputMap.get(key)
            SavedKey(key, inputName, name)
        }
        bindings.forEach { (key, name) -> field.bindKey(key, name) { handle(name) } }
    }

    private fun restoreKeys() {
        savedKeys.forEach { saved ->
            if (saved.inputName == null) field.inputMap.remove(saved.key)
            else field.inputMap.put(saved.key, saved.inputName)
        }
        savedKeys.forEach { field.actionMap.remove(it.actionName) }
        savedKeys = emptyList()
    }

    private fun handle(name: String) {
        when (name) {
            UP -> select(selected - 1)
            DOWN -> select(selected + 1)
            PAGE_UP -> select(selected - PAGE_ROWS)
            PAGE_DOWN -> select(selected + PAGE_ROWS)
            COMMIT -> commit(selected)
            ESCAPE -> close()
        }
        if (name != COMMIT && name != ESCAPE && isOpen) {
            view.show(field, pending?.caret ?: field.caretPosition, shown, selected)
            field.requestFocusInWindow()
        }
    }

    private val bindings: List<Pair<KeyStroke, String>>
        get() = listOf(
            KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0) to UP,
            KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0) to DOWN,
            KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_UP, 0) to PAGE_UP,
            KeyStroke.getKeyStroke(KeyEvent.VK_PAGE_DOWN, 0) to PAGE_DOWN,
            KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0) to COMMIT,
            // Tab commits only while the list is on screen (v7-01, option (c) of v6-04). The
            // editor's indent binding is saved here and put back on close, so a Tab with no
            // list around is still indentation — the failure direction we chose to keep.
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0) to COMMIT,
            KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0) to ESCAPE
        )

    private companion object {
        const val AUTO_DELAY_MS = 2000
        const val PAGE_ROWS = 10
        const val UP = "ktsidle.completion.up"
        const val DOWN = "ktsidle.completion.down"
        const val PAGE_UP = "ktsidle.completion.pageUp"
        const val PAGE_DOWN = "ktsidle.completion.pageDown"
        const val COMMIT = "ktsidle.completion.commit"
        const val ESCAPE = "ktsidle.completion.escape"
    }
}
