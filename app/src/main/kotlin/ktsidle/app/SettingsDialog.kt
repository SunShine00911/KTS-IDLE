package ktsidle.app

import ktsidle.app.editor.IndentStyle
import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.LanguageChoice
import ktsidle.app.i18n.UiText
import ktsidle.app.ui.MonoFonts
import ktsidle.app.ui.Palette
import ktsidle.app.ui.TextBold
import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import java.awt.Component
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.BorderFactory
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JOptionPane
import javax.swing.JPanel
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel

/**
 * The seven values 「视图 → 设置…」 edits, as one object.
 *
 * A value object rather than a handful of parameters: the panel has to read them as a
 * snapshot when the dialog opens and write them back as a set when it closes, and "the
 * user's answer" is a thing that either exists or does not (a cancel is the absence of one).
 */
data class EditorSettings(
    val fontSize: Int = TextSize.DEFAULT,
    val fontFamily: String = TextFace.DEFAULT,
    val indentWidth: Int = IndentStyle.DEFAULT,
    val lineNumbers: Boolean = true,
    val trimOnSave: Boolean = true,
    val language: LanguageChoice = LanguageChoice.AUTO,
    val fontBold: Boolean = false
)

/**
 * The controls (ticket A6, the face from v8-03, the language from v14-01, bold from ADR-0073),
 * built without a window. Split from the dialog so the part that can be wrong — "does the
 * combo mean 2, 4 or 8", "does choosing a face stick" — is testable without a display: a
 * [JPanel] constructs headless, a [javax.swing.JDialog] does not.
 *
 * Only what IDLE's `Configure → Fonts/Tabs` page holds and this editor actually has: the
 * family (monospaced only, see [MonoFonts]), the size, the bold switch, the indent width, the
 * switches we keep in this dialog rather than in a menu, and the language choice (ADR-0057).
 * Themes, key sets, extensions and help sources live in the parity ledger's deferred list;
 * opening a settings dialog is not a reason to build them.
 *
 * [families] is a parameter so a test names the fonts it pretends are installed; the real
 * dialog passes what the machine has.
 */
internal class SettingsForm(
    current: EditorSettings,
    families: List<String> = MonoFonts.families,
    private val labels: AppText = UiText.current
) : JPanel(GridBagLayout()) {

    private val widths = IndentStyle.ALLOWED

    /**
     * Auto, 简体中文, English. The two language names stay in their own language in either UI
     * (a reader looking for their own language should recognise it); only the auto option
     * is translated. Index order tracks [LanguageChoice].
     */
    internal val languageCombo = JComboBox<String>(
        arrayOf(labels["settings.languageAuto"], "简体中文", "English")
    ).apply {
        selectedIndex = current.language.ordinal.coerceIn(0, LanguageChoice.entries.lastIndex)
        accessibleContext.accessibleName = labels["settings.language"]
    }

    internal val fontFamilyCombo = JComboBox<String>(families.toTypedArray()).apply {
        selectedItem = current.fontFamily
        accessibleContext.accessibleName = labels["settings.fontFamily"]
    }

    internal val fontSizeSpinner = JSpinner(
        SpinnerNumberModel(
            current.fontSize.coerceIn(TextSize.MIN, TextSize.MAX),
            TextSize.MIN,
            TextSize.MAX,
            1
        )
    ).apply {
        accessibleContext.accessibleName = labels["settings.fontSize"]
        // The spinner's own text field is what gets typed in; without a name the tree has
        // an anonymous editable field inside a named spin box (ADR-0056).
        (editor as? JSpinner.DefaultEditor)?.textField?.accessibleContext?.accessibleName =
            labels["settings.fontSize"]
    }

    internal val fontBoldBox = JCheckBox(labels["settings.fontBold"], current.fontBold)

    internal val indentWidthCombo = JComboBox<String>(
        widths.map { labels.format("settings.indentSpaces", it) }.toTypedArray()
    ).apply {
        selectedIndex = widths.indexOf(IndentStyle.of(current.indentWidth).width).coerceAtLeast(0)
        accessibleContext.accessibleName = labels["settings.indentWidth"]
    }

    internal val lineNumbersBox = JCheckBox(labels["settings.lineNumbers"], current.lineNumbers)

    internal val trimOnSaveBox = JCheckBox(labels["settings.trimOnSave"], current.trimOnSave)

    init {
        border = BorderFactory.createEmptyBorder(16, 18, 12, 18)
        add(JLabel(labels["settings.language"]).apply { labelFor = languageCombo }, labelCell(0, 0))
        add(languageCombo, controlCell(1, 0))
        add(hint(labels["settings.languageHint"]), controlCell(1, 1))
        add(JLabel(labels["settings.fontFamily"]).apply { labelFor = fontFamilyCombo }, labelCell(0, 2))
        add(fontFamilyCombo, controlCell(1, 2))
        add(JLabel(labels["settings.fontSize"]).apply { labelFor = fontSizeSpinner }, labelCell(0, 3))
        add(fontSizeSpinner, controlCell(1, 3))
        add(fontBoldBox, controlCell(1, 4))
        add(JLabel(labels["settings.indentWidth"]).apply { labelFor = indentWidthCombo }, labelCell(0, 5))
        add(indentWidthCombo, controlCell(1, 5))
        // The one thing a user can get wrong here: expecting the file to be re-indented.
        // Saying it next to the control costs a line and saves a bug report.
        add(hint(labels["settings.indentHint"]), controlCell(1, 6))
        add(lineNumbersBox, controlCell(1, 7))
        add(trimOnSaveBox, controlCell(1, 8))
    }

    /** What the controls say now, with the widths mapped back from their labels. */
    fun current(): EditorSettings = EditorSettings(
        fontSize = fontSizeSpinner.value as Int,
        fontFamily = fontFamilyCombo.selectedItem as String,
        indentWidth = widths[indentWidthCombo.selectedIndex.coerceIn(widths.indices)],
        lineNumbers = lineNumbersBox.isSelected,
        trimOnSave = trimOnSaveBox.isSelected,
        language = LanguageChoice.entries[
            languageCombo.selectedIndex.coerceIn(0, LanguageChoice.entries.lastIndex)
        ],
        fontBold = fontBoldBox.isSelected
    )

    private fun hint(text: String): JLabel =
        JLabel(text).apply {
            font = font.deriveFont(Font.PLAIN, font.size2D - 1f)
            foreground = Palette.MUTED
        }

    private fun labelCell(x: Int, y: Int) = GridBagConstraints().apply {
        gridx = x
        gridy = y
        anchor = GridBagConstraints.LINE_END
        insets = Insets(5, 0, 5, 10)
    }

    private fun controlCell(x: Int, y: Int) = GridBagConstraints().apply {
        gridx = x
        gridy = y
        weightx = 1.0
        fill = GridBagConstraints.HORIZONTAL
        anchor = GridBagConstraints.LINE_START
        insets = Insets(5, 0, 5, 0)
    }
}

/**
 * Shows the form and reports the answer, or null for a cancel.
 *
 * Two buttons, not three: there is no live preview to apply separately, so an 「应用」 that
 * left the dialog open would either do nothing visible or do exactly what 「确定」 does. A
 * button whose only effect is to postpone the same work is a worse lie than its absence.
 */
internal object SettingsDialog {

    fun show(
        owner: Component?,
        current: EditorSettings,
        labels: AppText = UiText.current
    ): EditorSettings? {
        val form = SettingsForm(current, labels = labels)
        val options = arrayOf(labels["settings.ok"], labels["settings.cancel"])
        val choice = JOptionPane.showOptionDialog(
            owner,
            form,
            labels["settings.title"],
            JOptionPane.OK_CANCEL_OPTION,
            JOptionPane.PLAIN_MESSAGE,
            null,
            options,
            options[0]
        )
        return if (choice == 0) form.current() else null
    }
}
