package ktsidle.core.i18n

import java.util.Locale

/**
 * The languages this build can speak, shared by the window and the execution core (ADR-0057).
 *
 * Detection matches the primary language subtag: any `zh*` locale resolves to `zh-CN`, any
 * `en*` to `en-US`, and every other system language falls back to `en-US`. Matching the
 * subtag rather than the full tag is deliberate: a system set to `zh-TW` or `en-GB` still
 * reads the copy we ship, and the one Chinese translation we have is Simplified.
 */
enum class AppLanguage(val tag: String, val locale: Locale) {
    ZH_CN("zh-CN", Locale.SIMPLIFIED_CHINESE),
    EN_US("en-US", Locale.US);

    companion object {
        /** What an unsupported system language resolves to. */
        val FALLBACK: AppLanguage = EN_US

        fun detect(locale: Locale = Locale.getDefault()): AppLanguage =
            when (locale.language.lowercase(Locale.ROOT)) {
                "zh" -> ZH_CN
                "en" -> EN_US
                else -> FALLBACK
            }

        /** The stored tag, case-insensitively; null for anything this build does not know. */
        fun fromTag(tag: String?): AppLanguage? =
            entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) }
    }
}
