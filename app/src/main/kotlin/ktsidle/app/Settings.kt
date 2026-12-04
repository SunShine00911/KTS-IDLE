package ktsidle.app

import java.util.prefs.Preferences

/** A tiny key-value store, so the UI never reaches for the registry directly (ticket 08). */
interface Settings {
    fun get(key: String): String?
    fun put(key: String, value: String)
}

/**
 * Backed by [Preferences], which on Windows is `HKCU\Software\JavaSoft\Prefs` and on Linux
 * a file under `~/.java`. If the platform refuses (a locked-down `SecurityManager`, a
 * read-only home), the store degrades to memory rather than taking the window down: losing
 * a remembered argument is not worth failing to start.
 */
object PrefsSettings : Settings {

    private val prefs: Preferences? by lazy {
        runCatching { Preferences.userRoot().node("ktsidle") }.getOrNull()
    }
    private val fallback = MemorySettings()

    override fun get(key: String): String? =
        prefs?.let { runCatching { it.get(key, null) }.getOrNull() } ?: fallback.get(key)

    override fun put(key: String, value: String) {
        // `flush` is what makes the value survive a kill, not just an orderly shutdown.
        val stored = prefs?.let {
            runCatching {
                it.put(key, value)
                it.flush()
                true
            }.getOrDefault(false)
        } ?: false
        if (!stored) fallback.put(key, value)
    }
}

/** For tests and for the degraded path above. */
class MemorySettings(initial: Map<String, String> = emptyMap()) : Settings {
    private val values = LinkedHashMap(initial)

    override fun get(key: String): String? = values[key]

    override fun put(key: String, value: String) {
        values[key] = value
    }
}
