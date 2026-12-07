package ktsidle.app

/**
 * What the About box says (ADR-0036): the product version, the Kotlin runtime this copy was
 * actually built against, the JVM underneath, and the licence.
 *
 * The version has exactly one source — `build.gradle.kts` writes it into the jar manifest —
 * and this reads the manifest rather than keeping a constant that would drift on the next
 * release. Running from a classes directory (an IDE, the test suite) has no manifest, and
 * "开发构建" is then the honest answer: it also makes the first line of a bug report
 * obviously un-shipped.
 */
internal object About {

    const val NAME = "KTS IDLE"

    /** Matches the repository `LICENSE`. */
    const val LICENSE = "MIT"

    /** Shown when there is no manifest to read, i.e. when this is not a packaged build. */
    const val DEV = "开发构建"

    val version: String =
        About::class.java.`package`?.implementationVersion?.takeIf { it.isNotBlank() } ?: DEV

    /** The Kotlin runtime in this process; the same line scripts are compiled against. */
    val kotlin: String = KotlinVersion.CURRENT.toString()

    val vm: String = System.getProperty("java.version") ?: "未知"

    /**
     * One block of text for `JOptionPane`: nothing here needs a layout, and a dialog that
     * can be copied out of is worth more than one that is prettier.
     */
    fun text(): String = buildString {
        appendLine("$NAME  $version")
        appendLine()
        appendLine("Kotlin $kotlin · JVM $vm")
        append("许可：$LICENSE")
    }
}
