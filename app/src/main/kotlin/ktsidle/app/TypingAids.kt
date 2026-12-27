package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import ktsidle.app.repl.ReplInput
import java.awt.KeyboardFocusManager
import javax.swing.SwingUtilities
import javax.swing.text.JTextComponent

/**
 * Completion and call-tip wiring for every text surface in the window (ADR-0067).
 *
 * Apart from [KtsIdlePanel] because the pair is a small state machine of its own: each
 * surface gets its own [CompletionController] and [CallTipController], the REPL's pair is
 * created lazily on first use, the two popups close each other when one opens, and the Edit
 * menu needs to know which pair the keyboard is currently in. Every tab's aids stay in
 * [TabSet]; this class only builds them and routes the open/close calls.
 *
 * [canRequest], [complete] and [callTip] are the session callbacks the controllers ask; they
 * are lambdas wired by the panel so this class never holds a panel reference.
 */
internal class TypingAids(
    private val replInput: ReplInput,
    private val tabSet: TabSet,
    private val currentTab: () -> EditorTab,
    private val canRequest: () -> Boolean,
    private val complete: (String, (List<String>) -> Unit) -> Unit,
    private val callTip: (String, (String?) -> Unit) -> Unit,
    private val labels: AppText = UiText.current
) {

    /**
     * The REPL's aids, created on first use. `by lazy` keeps construction order irrelevant:
     * the pair closes over the session callbacks, which are initialized before any keystroke
     * can ask.
     */
    private val replCompletion by lazy { completionFor(replInput.textComponent()) }
    private val replCallTip by lazy { callTipFor(replInput.textComponent()) }
    private var replAidsReady = false

    /**
     * Two typing aids per text surface: completion and call tip (tickets v6-02/03). Each
     * tab has its own text component, so each tab gets its own controllers, but both use the
     * same class — the lesson ADR-0047 records from find: two implementations, two feels.
     */
    fun attach(tab: EditorTab) {
        // Completion in a script editor must land as one recorded replacement, so Ctrl+Z
        // takes back only the candidate and keeps the prefix the user typed (ADR-0066).
        val completion = completionFor(tab.editor.textComponent()) { start, length, replacement ->
            tab.editor.replaceCompletion(start, length, replacement)
        }
        val callTip = callTipFor(tab.editor.textComponent())
        tabSet.attachAids(tab, completion, callTip)
        tab.editor.onCompleteRequested = { completion.forceOpen() }
        tab.editor.onCallTipRequested = { callTip.forceOpen() }
    }

    /** Wires the REPL input's own completion and call tip; once, during window setup. */
    fun enableRepl() {
        replInput.onCompleteRequested = { replCompletion.forceOpen() }
        replInput.onCallTipRequested = { replCallTip.forceOpen() }
        replAidsReady = true
    }

    private fun completionFor(
        field: JTextComponent,
        replaceRange: ((Int, Int, String) -> Unit)? = null
    ) = CompletionController(
        field = field,
        canRequest = canRequest,
        request = { qualifier, answer -> complete(qualifier, answer) },
        labels = labels,
        onOpen = ::closeCallTips,
        replaceRange = replaceRange
    )

    private fun callTipFor(field: JTextComponent) = CallTipController(
        field = field,
        canRequest = canRequest,
        request = { callee, answer -> callTip(callee, answer) },
        onOpen = ::closeCompletions
    )

    /** Which surface the Edit menu acts on: wherever the keyboard was last (ADR-0047). */
    fun activeCompletion(): CompletionController? =
        if (replAidsReady && focusIsInRepl()) replCompletion else tabSet.completionOf(currentTab())

    fun activeCallTip(): CallTipController? =
        if (replAidsReady && focusIsInRepl()) replCallTip else tabSet.callTipOf(currentTab())

    private fun focusIsInRepl(): Boolean {
        val owner = KeyboardFocusManager.getCurrentKeyboardFocusManager().focusOwner
        return owner != null && SwingUtilities.isDescendingFrom(owner, replInput)
    }

    private fun closeCompletions() {
        // Called when a call tip opens: dismiss completion lists, but never the call tip that
        // triggered this — closing it would clear its pending callee before accept() records
        // it, so a later comma could no longer refresh the tip (ADR-0069).
        tabSet.closeCompletions()
        if (replAidsReady) replCompletion.close()
    }

    private fun closeCallTips() {
        tabSet.closeCallTips()
        if (replAidsReady) replCallTip.close()
    }

    /** A run, a tab switch or a stop: every timer and popup goes away. */
    fun closeTypingAids() {
        closeCompletions()
        closeCallTips()
    }

    /** Test seams: the window, not the popup, is what a headless test sees. */
    fun replCompletionVisible(): Boolean = replAidsReady && replCompletion.isOpen

    fun replCallTipVisible(): Boolean = replAidsReady && replCallTip.isShowing
}
