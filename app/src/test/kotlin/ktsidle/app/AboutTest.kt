package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.core.i18n.AppLanguage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * ADR-0036: a bug report's first line is "which version", and the About box is the only
 * place in the product that can answer it. The version comes from the jar manifest so there
 * is no second copy to forget on release day.
 */
class AboutTest {

    @Test
    fun `the about text names the product, the version and the licence`() {
        val text = About.text()

        assertTrue("KTS IDLE" in text, text)
        assertTrue(About.version in text, "the version has to be visible: $text")
        assertTrue("Kotlin ${KotlinVersion.CURRENT}" in text, "ADR-0036 asks for the Kotlin line: $text")
        assertTrue(About.LICENSE in text, "the licence has to match LICENSE (ADR-0062): $text")
        assertTrue("MITNC-1.0" in text, text)
    }

    @Test
    fun `a version is never blank`() {
        assertTrue(About.version.isNotBlank())
    }

    @Test
    fun `a build without a manifest says so instead of inventing a version`() {
        assumeTrue(
            About::class.java.`package`?.implementationVersion == null,
            "this classpath carries a manifest, so the fallback is not what is being exercised"
        )

        val zh = AppText(AppLanguage.ZH_CN)
        assertEquals(zh["about.devBuild"], About.version(zh))
    }
}
