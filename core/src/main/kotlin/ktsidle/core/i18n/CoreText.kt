package ktsidle.core.i18n

import java.util.concurrent.ConcurrentHashMap

/**
 * Wording produced inside the execution core: session notices, diagnostics, protocol
 * errors and output markers (ADR-0057).
 *
 * The language is process-wide and fixed at start-up. The window sets it from the user's
 * language preference, and [ktsidle.core.ProcessSession] passes the same tag to the child
 * JVM with `-Dktsidle.language=…`, so the process that formats a diagnostic and the process
 * that displays it agree. Reading the system property at class load also covers the child,
 * the self-check and tests that never touch the window.
 */
object CoreText {

    @Volatile
    var language: AppLanguage = initialLanguage()

    private val catalogs = ConcurrentHashMap<AppLanguage, TextCatalog>()

    operator fun get(key: String): String = catalog(language)[key]

    fun format(key: String, vararg args: Any?): String = catalog(language).format(key, *args)

    /** Every key a language defines; the parity test reads both bundles through this. */
    fun keys(language: AppLanguage): Set<String> = catalog(language).keys

    private fun catalog(target: AppLanguage): TextCatalog =
        catalogs.computeIfAbsent(target) {
            TextCatalog.load("/ktsidle/core/messages_${it.tag}.properties", it)
        }

    private fun initialLanguage(): AppLanguage =
        AppLanguage.fromTag(System.getProperty("ktsidle.language")) ?: AppLanguage.detect()
}
