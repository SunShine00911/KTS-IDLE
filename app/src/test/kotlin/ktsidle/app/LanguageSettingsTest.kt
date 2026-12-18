package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.LanguageChoice
import ktsidle.app.i18n.LanguagePreference
import ktsidle.core.i18n.AppLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * ADR-0057: the language travels from the settings dialog into the same persisted store the
 * next launch reads, and the status line says a restart is what applies it.
 */
class LanguageSettingsTest : PanelFixture() {

    @Test
    fun `choosing a new language persists it and says restart is needed`() {
        val store = MemorySettings()
        val en = AppText(AppLanguage.EN_US)
        val panel = KtsIdlePanel(
            session(),
            direct,
            labels = en,
            languagePreference = LanguagePreference(store)
        , documentIo = DocumentIo(direct))
        panel.editSettings = { current -> current.copy(language = LanguageChoice.EN_US) }

        onEdt { panel.openSettings() }

        assertEquals("en-US", store.get(LanguagePreference.KEY_LANGUAGE))
        assertEquals(en["settings.languageSavedRestart"], onEdt { panel.statusText() })
    }

    @Test
    fun `keeping the language says the settings were saved without the restart note`() {
        val store = MemorySettings()
        val en = AppText(AppLanguage.EN_US)
        val panel = KtsIdlePanel(
            session(),
            direct,
            labels = en,
            languagePreference = LanguagePreference(store)
        , documentIo = DocumentIo(direct))
        panel.editSettings = { it.copy(indentWidth = 2) }

        onEdt { panel.openSettings() }

        assertEquals(LanguageChoice.AUTO, LanguagePreference(store).choice)
        assertEquals(en["settings.saved"], onEdt { panel.statusText() })
    }

    @Test
    fun `the dialog opens on the stored language`() {
        val store = MemorySettings()
        val panel = KtsIdlePanel(
            session(),
            direct,
            labels = AppText(AppLanguage.EN_US),
            languagePreference = LanguagePreference(store)
        , documentIo = DocumentIo(direct))
        store.put(LanguagePreference.KEY_LANGUAGE, LanguageChoice.ZH_CN.stored)
        var seen: LanguageChoice? = null
        panel.editSettings = { current ->
            seen = current.language
            null
        }

        onEdt { panel.openSettings() }

        assertEquals(LanguageChoice.ZH_CN, seen)
    }
}
