package ktsidle.app.ui

import ktsidle.app.Settings
import ktsidle.core.Log
import java.awt.Font
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The window's one body font family (ticket v8-03), the sibling of [TextSize].
 *
 * Same shape and same lifetime on purpose: it is a value the text surfaces *share*, not a copy
 * each of them keeps. A family chosen in the settings dialog reaches every tab, the console
 * and the shell input, and a tab opened later is built with it — the failure ADR-0043 fixed
 * for the size is the failure this avoids for the family.
 *
 * A name the machine no longer has is replaced by [DEFAULT] on the way in and on the way out:
 * `Font("Gone Face", ...)` does not throw, it silently substitutes a proportional face, and a
 * proportional face breaks the column assumptions (see [MonoFonts]).
 *
 * [settings] is optional for the same reason as [TextSize]'s: without a store the family lives
 * as long as the window, which is what a test and `--acceptance` want. [available] is injected
 * so tests name the fonts they pretend are installed.
 */
class TextFace(
    private val settings: Settings? = null,
    initial: String = stored(settings),
    private val available: () -> Collection<String> = { MonoFonts.families }
) {

    /** Current family; changed only through [set]. */
    var family: String = usable(initial)
        private set

    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()

    /**
     * Applies and remembers [value]; returns the family actually in effect, so a caller can
     * tell a fallback from the face it asked for.
     */
    fun set(value: String): String {
        val next = usable(value)
        if (next == family) return family
        family = next
        settings?.put(KEY, next)
        listeners.forEach { listener ->
            // One surface that cannot change face must not leave the others on the old one.
            runCatching { listener(next) }.onFailure { failure ->
                Log.write("[text-face] a listener failed: ${failure::class.java.name}: ${failure.message}")
            }
        }
        return next
    }

    /** Called with the new family after every real change; returns the unsubscribe handle. */
    fun onChange(listener: (String) -> Unit): () -> Unit {
        listeners += listener
        return { listeners.remove(listener) }
    }

    /** Test seam: a closed text surface must not stay in the shared list. */
    internal fun listenerCount(): Int = listeners.size

    private fun usable(name: String): String {
        val trimmed = name.trim()
        return if (trimmed.isNotEmpty() && trimmed in available()) trimmed else DEFAULT
    }

    companion object {
        const val KEY = "text.family"

        /** What every surface was drawn in before the face became a setting. */
        val DEFAULT: String = Font.MONOSPACED

        private fun stored(settings: Settings?): String = settings?.get(KEY) ?: DEFAULT
    }
}
