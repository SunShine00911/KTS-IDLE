package ktsidle.app

import ktsidle.app.editor.IndentStyle

/**
 * Editor appearance the user chose once and expects to see on every tab (ticket 04).
 *
 * Values live in [Settings] rather than in a field of the panel because they describe the
 * window, not the document: closing a tab must not reset them, and a restart must not either.
 * A missing key means "the default", which is why every getter ends in a default instead of
 * throwing.
 *
 * The store is injected so tests and `--acceptance` never write the real registry — the same
 * arrangement [ktsidle.app.ui.TextSize] uses (ADR-0043).
 */
class EditorPreferences(private val settings: Settings) {

    /**
     * Whether the line-number column is drawn. On by default: it is what a beginner expects and
     * what every earlier version shipped. Only an explicit "false" turns it off, so a value
     * written by a future version — or a hand-edited registry — falls back to the default
     * instead of silently hiding the column.
     */
    var lineNumbers: Boolean
        get() = settings.get(KEY_LINE_NUMBERS) != FALSE
        set(value) = settings.put(KEY_LINE_NUMBERS, if (value) TRUE else FALSE)

    /** Whether the block-context strip above the text is drawn (ticket 02). On by default. */
    var codeContext: Boolean
        get() = settings.get(KEY_CODE_CONTEXT) != FALSE
        set(value) = settings.put(KEY_CODE_CONTEXT, if (value) TRUE else FALSE)

    /**
     * One indentation level, in columns (ADR-0045). Four unless the user chose 2 or 8.
     *
     * Both ends go through [IndentStyle.of], so a value written by an older build or by hand
     * — 3, "wide", a leftover from a future version — is read back as the default rather than
     * reaching the editor as a width no rule knows what to do with.
     */
    var indentWidth: Int
        get() = IndentStyle.of(storedWidth()).width
        set(value) = settings.put(KEY_INDENT_WIDTH, IndentStyle.of(value).width.toString())

    /**
     * Trailing whitespace is stripped on save unless this is turned off (spec v2, kept in
     * ADR-0038). On by default: it is what the editor has done since the switch existed, and
     * the dialog is there to let a user opt out, not to quietly change their documents.
     */
    var trimOnSave: Boolean
        get() = settings.get(KEY_TRIM_ON_SAVE) != FALSE
        set(value) = settings.put(KEY_TRIM_ON_SAVE, if (value) TRUE else FALSE)

    private fun storedWidth(): Int =
        settings.get(KEY_INDENT_WIDTH)?.toIntOrNull() ?: IndentStyle.DEFAULT

    private companion object {
        const val KEY_LINE_NUMBERS = "view/line-numbers"
        const val KEY_CODE_CONTEXT = "view/code-context"
        const val KEY_INDENT_WIDTH = "edit/indent-width"
        const val KEY_TRIM_ON_SAVE = "edit/trim-on-save"
        const val TRUE = "true"
        const val FALSE = "false"
    }
}
