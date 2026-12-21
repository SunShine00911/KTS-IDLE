package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

/**
 * What the About box says (ADR-0036): the product version, the Kotlin runtime this copy was
 * actually built against, the JVM underneath, and the licence.
 *
 * The version has exactly one source — `build.gradle.kts` writes it into the jar manifest —
 * and this reads the manifest rather than keeping a constant that would drift on the next
 * release. Running from a classes directory (an IDE, the test suite) has no manifest, and
 * `about.devBuild` is then the honest answer: it also makes the first line of a bug report
 * obviously un-shipped.
 */
internal object About {

    const val NAME = "KTS IDLE"

    /** Matches the repository `LICENSE` (ADR-0062). */
    const val LICENSE = "MITNC-1.0"

    val version: String get() = version(UiText.current)

    /** The version as a user of [text] would read it, including the dev-build placeholder. */
    fun version(text: AppText): String =
        About::class.java.`package`?.implementationVersion?.takeIf { it.isNotBlank() } ?: text["about.devBuild"]

    /** The Kotlin runtime in this process; the same line scripts are compiled against. */
    val kotlin: String = KotlinVersion.CURRENT.toString()

    val vm: String get() = System.getProperty("java.version") ?: UiText.current["about.unknown"]

    /**
     * One block of text for `JOptionPane`: nothing here needs a layout, and a dialog that
     * can be copied out of is worth more than one that is prettier.
     */
    fun text(text: AppText = UiText.current): String = buildString {
        appendLine("$NAME  ${version(text)}")
        appendLine()
        appendLine("Kotlin $kotlin · JVM ${System.getProperty("java.version") ?: text["about.unknown"]}")
        append(text.format("about.license", LICENSE))
    }
}
