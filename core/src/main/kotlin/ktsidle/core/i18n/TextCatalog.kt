package ktsidle.core.i18n

import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.Properties

/**
 * One language's message table, loaded from a UTF-8 `.properties` resource (ADR-0057).
 *
 * Keys are dotted (`menu.file`, `status.ready`); values carry `{0}`, `{1}` placeholders for
 * [format]. A missing key is a hard error naming the resource and language: silently
 * falling back to the key or to the other language would ship a half-translated window
 * nobody notices in review.
 */
class TextCatalog private constructor(
    val language: AppLanguage,
    val source: String,
    private val values: Map<String, String>
) {

    operator fun get(key: String): String =
        values[key] ?: throw MissingTextException(language, source, key)

    /** Replaces only `{n}` tokens for which an argument exists; literal braces stay put. */
    fun format(key: String, vararg args: Any?): String {
        val template = get(key)
        if (args.isEmpty()) return template
        return PLACEHOLDER.replace(template) { match ->
            val index = match.groupValues[1].toInt()
            args.getOrNull(index)?.toString() ?: match.value
        }
    }

    val keys: Set<String> get() = values.keys

    companion object {
        private val PLACEHOLDER = Regex("\\{(\\d+)}")

        fun load(resource: String, language: AppLanguage): TextCatalog {
            val stream = TextCatalog::class.java.getResourceAsStream(resource)
                ?: throw MissingTextResourceException(resource, language)
            val properties = Properties()
            InputStreamReader(stream, StandardCharsets.UTF_8).use(properties::load)
            val values = properties.stringPropertyNames().associateWith { properties.getProperty(it) }
            return TextCatalog(language, resource, values)
        }
    }
}

/** Asked for a key the bundle does not define; a wiring bug, so it fails loud. */
class MissingTextException(
    val language: AppLanguage,
    val source: String,
    val key: String
) : IllegalStateException("missing text key '$key' in $source (${language.tag})")

/** The bundle itself was not on the classpath, which means the build dropped a resource. */
class MissingTextResourceException(val resource: String, val language: AppLanguage) :
    IllegalStateException("missing text resource $resource (${language.tag})")
