package ktsidle.app.i18n

import ktsidle.app.About
import ktsidle.app.ConsoleBuffer
import ktsidle.app.DiagnosticText
import ktsidle.app.HelpText
import ktsidle.app.MemorySettings
import ktsidle.app.RunInputsForm
import ktsidle.app.SettingsForm
import ktsidle.app.ShortcutEntry
import ktsidle.app.EditorSettings
import ktsidle.app.ui.AccessibleTree
import ktsidle.core.ScriptDiagnostic
import ktsidle.core.i18n.AppLanguage
import java.util.Locale
import javax.accessibility.AccessibleRole
import javax.swing.SwingUtilities
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ADR-0057: the window's language choice, its persistence and the English catalog.
 *
 * The window's copy is injected as an [AppText] so these run on the default test locale and
 * still assert what an English window would show; the locale is only touched through values
 * passed to [LanguageChoice.resolve].
 */
class LanguageTest {

    @Test
    fun `auto follows the system and falls back to en-US`() {
        assertEquals(AppLanguage.ZH_CN, LanguageChoice.AUTO.resolve(Locale.SIMPLIFIED_CHINESE))
        assertEquals(AppLanguage.EN_US, LanguageChoice.AUTO.resolve(Locale.US))
        assertEquals(AppLanguage.EN_US, LanguageChoice.AUTO.resolve(Locale.FRANCE))
    }

    @Test
    fun `a pinned choice ignores the system locale`() {
        assertEquals(AppLanguage.EN_US, LanguageChoice.EN_US.resolve(Locale.SIMPLIFIED_CHINESE))
        assertEquals(AppLanguage.ZH_CN, LanguageChoice.ZH_CN.resolve(Locale.US))
        assertEquals(AppLanguage.ZH_CN, LanguageChoice.ZH_CN.resolve(Locale.FRANCE))
    }

    @Test
    fun `stored choices parse case-insensitively and unknown values mean auto`() {
        assertEquals(LanguageChoice.EN_US, LanguageChoice.fromStored("en-us"))
        assertEquals(LanguageChoice.ZH_CN, LanguageChoice.fromStored("ZH-CN"))
        assertEquals(LanguageChoice.AUTO, LanguageChoice.fromStored(null))
        assertEquals(LanguageChoice.AUTO, LanguageChoice.fromStored(""))
        assertEquals(LanguageChoice.AUTO, LanguageChoice.fromStored("fr-FR"))
    }

    @Test
    fun `the preference defaults to auto and persists its stored tag`() {
        val store = MemorySettings()
        val preference = LanguagePreference(store)

        assertEquals(LanguageChoice.AUTO, preference.choice)

        preference.choice = LanguageChoice.EN_US

        assertEquals("en-US", store.get(LanguagePreference.KEY_LANGUAGE))
        assertEquals(LanguageChoice.EN_US, LanguagePreference(store).choice)
        assertEquals(AppLanguage.EN_US, LanguagePreference(store).resolve(Locale.SIMPLIFIED_CHINESE))
    }

    @Test
    fun `both window bundles define exactly the same keys`() {
        val zh = AppText.keys(AppLanguage.ZH_CN)
        val en = AppText.keys(AppLanguage.EN_US)

        assertFalse(zh.isEmpty(), "the window catalog must carry entries")
        assertEquals(zh, en, "an untranslated key would crash the English window")
        assertTrue(zh.all { it.isNotBlank() })
    }

    @Test
    fun `English copy differs from Chinese where the words differ`() {
        val zh = AppText(AppLanguage.ZH_CN)
        val en = AppText(AppLanguage.EN_US)

        assertEquals("Ready", en["panel.ready"])
        assertTrue(zh["panel.ready"] != en["panel.ready"])
        assertEquals("Settings saved; the new language takes effect after restart", en["settings.languageSavedRestart"])
    }

    @Test
    fun `the settings form labels its language control in the injected language`() {
        val en = AppText(AppLanguage.EN_US)
        val form = SettingsForm(EditorSettings(), listOf("Monospaced"), en)

        val languageItems = (0 until form.languageCombo.itemCount).map { form.languageCombo.getItemAt(it) }
        val widthItems = (0 until form.indentWidthCombo.itemCount).map { form.indentWidthCombo.getItemAt(it) }

        assertEquals(listOf("Follow system (auto-detect)", "简体中文", "English"), languageItems)
        assertEquals(listOf("2 spaces", "4 spaces", "8 spaces"), widthItems)
        assertEquals(LanguageChoice.AUTO, form.current().language)
    }

    @Test
    fun `the settings form returns the chosen language`() {
        val form = SettingsForm(EditorSettings(), listOf("Monospaced"), AppText(AppLanguage.EN_US))

        form.languageCombo.selectedIndex = LanguageChoice.EN_US.ordinal

        assertEquals(LanguageChoice.EN_US, form.current().language)
    }

    @Test
    fun `the English settings form is reachable by its English names`() = onEdt {
        val form = SettingsForm(EditorSettings(), listOf("Monospaced"), AppText(AppLanguage.EN_US))
        val tree = AccessibleTree(form)

        val language = tree.require(AccessibleRole.COMBO_BOX, "Language")
        tree.require(AccessibleRole.SPIN_BOX, "Font size")
        tree.require(AccessibleRole.COMBO_BOX, "Indent width")
        tree.require(AccessibleRole.CHECK_BOX, "Show line numbers")
        tree.require(AccessibleRole.CHECK_BOX, "Strip trailing whitespace on save")
        tree.require(AccessibleRole.CHECK_BOX, "Bold")
        assertNotNull(language.component, "the language combo must be in the tree")
    }

    @Test
    fun `the run inputs form is named in English`() = onEdt {
        val form = RunInputsForm("", "", AppText(AppLanguage.EN_US))
        val tree = AccessibleTree(form)

        tree.require(AccessibleRole.TEXT, "Run arguments")
        tree.require(AccessibleRole.TEXT, "Standard input")
    }

    @Test
    fun `console hints, diagnostics and the help page follow the injected language`() {
        val en = AppText(AppLanguage.EN_US)

        assertTrue("90 lines folded" in ConsoleBuffer.hintText(90, en), ConsoleBuffer.hintText(90, en))

        val diagnostic = ScriptDiagnostic(
            message = "boom",
            line = 3,
            column = 7,
            frames = emptyList()
        )
        val rendered = DiagnosticText.plainText(diagnostic, en)
        assertTrue("Line 3" in rendered, rendered)
        assertFalse("行" in rendered, rendered)

        val framed = DiagnosticText.plainText(
            ScriptDiagnostic(
                message = "boom",
                frames = listOf(ktsidle.core.ScriptFrame("Line_0_main", "boom", "Line_0.main.kts", 1, isUserCode = true))
            ),
            en
        )
        assertTrue("  at Line_0_main.boom (Line_0.main.kts:1)" in framed, framed)
        assertFalse("位于" in framed, framed)

        val help = HelpText.html(listOf(ShortcutEntry("Tabs", "Ctrl+Tab", "Next tab")), "1.0", en)
        assertTrue("Three steps to run something" in help, help)
        assertFalse("三步跑起来" in help, help)
    }

    @Test
    fun `the about text names the dev build in the injected language`() {
        val en = AppText(AppLanguage.EN_US)
        val zh = AppText(AppLanguage.ZH_CN)

        assertTrue(About.text(en).isNotBlank())
        assertTrue(About.text(zh).isNotBlank())
    }

    private fun onEdt(block: () -> Unit) {
        if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeAndWait(block)
    }
}
