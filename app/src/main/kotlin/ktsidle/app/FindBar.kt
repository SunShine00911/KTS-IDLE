package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import ktsidle.app.editor.Search
import ktsidle.app.ui.action
import ktsidle.app.ui.bindKey
import ktsidle.app.ui.guardClipboardActions
import ktsidle.core.Log
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.KeyEvent
import javax.swing.BorderFactory
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

/**
 * The find/replace strip above the editor (ticket 05).
 *
 * Not a dialog on purpose: a modal box breaks the edit–search–edit rhythm this ticket
 * exists to fix. The bar only collects input and reports the match counter; every decision
 * about which document to search is the panel's, because the bar does not know about tabs.
 */
class FindBar(private val labels: AppText = UiText.current) : JPanel(BorderLayout()) {

    private val queryField = JTextField(24).apply {
        accessibleContext.accessibleName = labels["find.queryName"]
    }
    private val replaceField = JTextField(24).apply {
        accessibleContext.accessibleName = labels["find.replaceName"]
    }
    private val counter = JLabel("")
    private val caseBox = JCheckBox(labels["find.caseSensitive"])
    private val wordBox = JCheckBox(labels["find.wholeWord"])
    private val regexBox = JCheckBox(labels["find.regex"])
    private val wrapBox = JCheckBox(labels["find.wrap"], true)
    private val replaceRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0))
    private val history = mutableListOf<String>()
    private var historyIndex = -1

    var onQueryChanged: () -> Unit = {}
    var onNext: () -> Unit = {}
    var onPrevious: () -> Unit = {}
    var onSelectAll: () -> Unit = {}
    var onReplace: () -> Unit = {}
    var onReplaceAll: () -> Unit = {}
    var onClose: () -> Unit = {}

    /** Where a clipboard action the system refuses is reported (ADR-0069). */
    internal var onClipboardFailed: (Throwable) -> Unit = { failure ->
        Log.write("[find] clipboard action failed: ${failure.javaClass.name}: ${failure.message}")
    }

    private val findRow = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0))

    init {
        border = BorderFactory.createEmptyBorder(2, 6, 2, 6)
        counter.font = counter.font.deriveFont(Font.PLAIN, 11f)
        queryField.guardClipboardActions { onClipboardFailed(it) }
        replaceField.guardClipboardActions { onClipboardFailed(it) }

        findRow.add(JLabel(labels["find.find"]).apply { labelFor = queryField })
        findRow.add(queryField)
        findRow.add(counter)
        findRow.add(caseBox)
        findRow.add(wordBox)
        findRow.add(regexBox)
        findRow.add(wrapBox)
        findRow.add(JButton(labels["find.next"]).apply { isFocusable = false; addActionListener { onNext() } })
        findRow.add(JButton(labels["find.selectAll"]).apply { isFocusable = false; addActionListener { onSelectAll() } })
        findRow.add(JButton(labels["find.close"]).apply { isFocusable = false; addActionListener { onClose() } })

        replaceRow.add(JLabel(labels["find.replaceWith"]).apply { labelFor = replaceField })
        replaceRow.add(replaceField)
        replaceRow.add(JButton(labels["find.replace"]).apply { isFocusable = false; addActionListener { onReplace() } })
        replaceRow.add(JButton(labels["find.replaceAll"]).apply { isFocusable = false; addActionListener { onReplaceAll() } })
        replaceRow.isVisible = false

        add(findRow, BorderLayout.NORTH)
        add(replaceRow, BorderLayout.SOUTH)

        val watcher = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = onQueryChanged()
            override fun removeUpdate(e: DocumentEvent) = onQueryChanged()
            override fun changedUpdate(e: DocumentEvent) = onQueryChanged()
        }
        // Only the query and the options define the match set. Editing the replacement text
        // is not a new search: listening to it reset the current match index to "none", so
        // the first Replace after typing a replacement only jumped to the match it skipped.
        queryField.document.addDocumentListener(watcher)
        caseBox.addActionListener { onQueryChanged() }
        wordBox.addActionListener { onQueryChanged() }
        regexBox.addActionListener { onQueryChanged() }
        wrapBox.addActionListener { onQueryChanged() }

        // Enter walks the matches; Shift+Enter walks back; Alt+Enter takes them all.
        queryField.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), "find-next") {
            remember(queryField.text)
            onNext()
        }
        queryField.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.SHIFT_DOWN_MASK), "find-previous") {
            remember(queryField.text)
            onPrevious()
        }
        queryField.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, KeyEvent.ALT_DOWN_MASK), "find-all") {
            onSelectAll()
        }
        // history[0] is the most recent entry and -1 is "what I am typing now": up walks
        // towards newer entries, down back towards the draft.
        queryField.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_UP, 0), "find-history-back") { walkHistory(1) }
        queryField.bindKey(KeyStroke.getKeyStroke(KeyEvent.VK_DOWN, 0), "find-history-forward") { walkHistory(-1) }

        // Esc anywhere in the bar puts the user back in the text.
        //
        // The binding has to be reachable from the text fields, not only from this panel: Swing
        // routes a keystroke from the focused component upwards through the ancestors'
        // WHEN_ANCESTOR_OF_FOCUSED_COMPONENT maps and never consults a parent's WHEN_FOCUSED
        // one. The query field always holds the keyboard, so a panel-only binding left Esc dead.
        val escapes = KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0)
        // A lambda, not `body = onClose`: the panel assigns `onClose` after this runs, and
        // capturing the property here would leave Esc wired to the constructor default.
        val close = action("find-close") { onClose() }
        actionMap.put("find-close", close)
        inputMap.put(escapes, "find-close")
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(escapes, "find-close")
        for (field in listOf(queryField, replaceField)) {
            field.inputMap.put(escapes, "find-close")
            field.actionMap.put("find-close", close)
        }
    }

    fun options(): Search.Options =
        Search.Options(caseBox.isSelected, wordBox.isSelected, wrapBox.isSelected, regexBox.isSelected)

    /** Test seam: the box that decides whether stepping past the last match turns around. */
    internal fun wrapBoxView(): JCheckBox = wrapBox

    /** Test seam: the box that turns the query into a pattern. */
    internal fun regexBoxView(): JCheckBox = regexBox

    fun query(): String = queryField.text

    fun replacement(): String = replaceField.text

    fun setCounter(text: String) {
        counter.text = text
    }

    internal fun counterText(): String = counter.text

    /** Test seam: typing into the field goes through the same listener a keystroke would. */
    internal fun setQuery(text: String) {
        queryField.text = text
    }

    /** Whether the replace row is on screen, so a caller can reopen the bar without hiding it. */
    fun isReplacing(): Boolean = replaceRow.isVisible

    internal fun setReplacement(text: String) {
        replaceField.text = text
    }

    /** Test seam: the field that actually holds the keyboard when the bar is open. */
    internal fun queryFieldView(): JTextField = queryField

    fun showReplacing(replacing: Boolean) {
        replaceRow.isVisible = replacing
        revalidate()
    }

    fun focusQuery() {
        queryField.requestFocusInWindow()
        queryField.selectAll()
    }

    fun focusReplacement() {
        replaceField.requestFocusInWindow()
    }

    /** At most a handful of recent queries; `↑`/`↓` walk them like a shell history. */
    private fun remember(text: String) {
        if (text.isBlank()) return
        history.remove(text)
        history.add(0, text)
        while (history.size > 10) history.removeAt(history.size - 1)
        historyIndex = -1
    }

    private fun walkHistory(step: Int) {
        if (history.isEmpty()) return
        historyIndex = (historyIndex + step).coerceIn(-1, history.size - 1)
        val text = if (historyIndex < 0) "" else history[historyIndex]
        queryField.text = text
    }
}
