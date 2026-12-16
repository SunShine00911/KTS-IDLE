package ktsidle.app.i18n

import ktsidle.app.PrefsSettings
import ktsidle.app.Settings
import ktsidle.core.i18n.AppLanguage
import ktsidle.core.i18n.TextCatalog
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * The window's message table for one language (ADR-0057).
 *
 * Same strict catalog the execution core uses: unknown keys and missing bundles fail loud,
 * placeholders are `{0}`, `{1}`. Every widget that shows text holds or is passed the [AppText]
 * for the window it belongs to, so a test can build an English panel on a Chinese machine
 * without touching process-global state.
 */
class AppText(val language: AppLanguage) {

    operator fun get(key: String): String = catalog(language)[key]

    fun format(key: String, vararg args: Any?): String = catalog(language).format(key, *args)

    companion object {
        private const val RESOURCE = "/ktsidle/app/messages_%s.properties"
        private val catalogs = ConcurrentHashMap<AppLanguage, TextCatalog>()

        fun keys(language: AppLanguage): Set<String> = catalog(language).keys

        private fun catalog(language: AppLanguage): TextCatalog =
            catalogs.computeIfAbsent(language) {
                TextCatalog.load(RESOURCE.format(it.tag), it)
            }
    }
}

/** The language the system reports, resolved the same way the window resolves `auto`. */
object UiText {
    val current: AppText get() = AppText(AppLanguage.detect(Locale.getDefault()))
}

/** The three values of the language setting: follow the system, or pin one language. */
enum class LanguageChoice(val stored: String) {
    AUTO("auto"),
    ZH_CN("zh-CN"),
    EN_US("en-US");

    fun resolve(locale: Locale = Locale.getDefault()): AppLanguage = when (this) {
        AUTO -> AppLanguage.detect(locale)
        ZH_CN -> AppLanguage.ZH_CN
        EN_US -> AppLanguage.EN_US
    }

    companion object {
        /** Absent, blank, or written by a newer build all mean "follow the system". */
        fun fromStored(stored: String?): LanguageChoice =
            entries.firstOrNull { it.stored.equals(stored, ignoreCase = true) } ?: AUTO
    }
}

/**
 * The language setting in the user's store (ADR-0057). Default is [LanguageChoice.AUTO]:
 * detect the system language, and fall back to en-US when it is neither zh nor en.
 *
 * Changing the setting is persisted immediately but applied on the next launch; rebuilding
 * every widget and menu label live would be a second window lifecycle for a rare choice.
 */
class LanguagePreference(private val settings: Settings = PrefsSettings) {

    var choice: LanguageChoice
        get() = LanguageChoice.fromStored(settings.get(KEY_LANGUAGE))
        set(value) = settings.put(KEY_LANGUAGE, value.stored)

    fun resolve(locale: Locale = Locale.getDefault()): AppLanguage = choice.resolve(locale)

    companion object {
        const val KEY_LANGUAGE = "ui/language"
    }
}
