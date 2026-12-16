package ktsidle.core.i18n

import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ADR-0057: the two languages, the system-language probe and its fallback.
 *
 * The probe has to be generous with subtags (`zh-TW` and `en-GB` both read the copy we ship)
 * and definite about everything else: a machine in French gets `en-US`, never an empty screen
 * and never Chinese. The catalog itself fails loud on a missing key or bundle.
 */
class AppLanguageTest {

    @Test
    fun `Chinese locales of any region resolve to zh-CN`() {
        assertEquals(AppLanguage.ZH_CN, AppLanguage.detect(Locale.SIMPLIFIED_CHINESE))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.detect(Locale.TRADITIONAL_CHINESE))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.detect(Locale.forLanguageTag("zh-HK")))
    }

    @Test
    fun `English locales of any region resolve to en-US`() {
        assertEquals(AppLanguage.EN_US, AppLanguage.detect(Locale.US))
        assertEquals(AppLanguage.EN_US, AppLanguage.detect(Locale.UK))
        assertEquals(AppLanguage.EN_US, AppLanguage.detect(Locale.forLanguageTag("en-AU")))
    }

    @Test
    fun `every other system language falls back to en-US`() {
        for (tag in listOf("fr-FR", "de-DE", "ja-JP", "ru-RU", "ar-EG", "pt-BR")) {
            assertEquals(AppLanguage.FALLBACK, AppLanguage.detect(Locale.forLanguageTag(tag)), tag)
        }
        assertEquals(AppLanguage.EN_US, AppLanguage.FALLBACK)
    }

    @Test
    fun `a stored tag parses case-insensitively and unknown values are null`() {
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromTag("zh-CN"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromTag("ZH-cn"))
        assertEquals(AppLanguage.EN_US, AppLanguage.fromTag("en-US"))
        assertNull(AppLanguage.fromTag(null))
        assertNull(AppLanguage.fromTag(""))
        assertNull(AppLanguage.fromTag("fr-FR"))
    }

    @Test
    fun `each language carries the locale that names it`() {
        assertEquals("zh", AppLanguage.ZH_CN.locale.language)
        assertEquals("en", AppLanguage.EN_US.locale.language)
        assertEquals(AppLanguage.ZH_CN, AppLanguage.detect(AppLanguage.ZH_CN.locale))
        assertEquals(AppLanguage.EN_US, AppLanguage.detect(AppLanguage.EN_US.locale))
    }

    @Test
    fun `a catalog replaces placeholders and keeps missing ones literal`() {
        val catalog = TextCatalog.load("/ktsidle/core/messages_en-US.properties", AppLanguage.EN_US)

        assertEquals("Invalid dependency coordinate: 'x'; expected group:artifact:version",
            catalog.format("core.depends.invalidCoordinate", "x"))
        assertEquals("chunkBytes must be at least 4, was {0}", catalog.format("core.output.chunkBytes"))
        assertEquals("chunkBytes must be at least 4, was 3", catalog.format("core.output.chunkBytes", 3))
    }

    @Test
    fun `a missing key fails loud with the resource and language`() {
        val catalog = TextCatalog.load("/ktsidle/core/messages_en-US.properties", AppLanguage.EN_US)

        val failure = assertThrows(MissingTextException::class.java) { catalog["core.noSuchKey"] }

        assertEquals("core.noSuchKey", failure.key)
        assertEquals(AppLanguage.EN_US, failure.language)
        assertTrue("/ktsidle/core/messages_en-US.properties" in failure.message.orEmpty(), failure.message)
    }

    @Test
    fun `a missing bundle fails loud instead of returning an empty table`() {
        val failure = assertThrows(MissingTextResourceException::class.java) {
            TextCatalog.load("/ktsidle/core/messages_fr-FR.properties", AppLanguage.EN_US)
        }

        assertTrue("messages_fr-FR.properties" in failure.resource, failure.resource)
        assertTrue(AppLanguage.EN_US == failure.language)
    }

    @Test
    fun `both core bundles define exactly the same keys`() {
        val zh = CoreText.keys(AppLanguage.ZH_CN)
        val en = CoreText.keys(AppLanguage.EN_US)

        assertFalse(zh.isEmpty(), "the core catalog must carry entries")
        assertEquals(zh, en, "an untranslated key would surface as a crash in the other language")
    }
}
