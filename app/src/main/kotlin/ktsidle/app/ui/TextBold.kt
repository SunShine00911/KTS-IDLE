package ktsidle.app.ui

import ktsidle.app.Settings
import ktsidle.core.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The window's one bold switch for body text (ADR-0073), the sibling of [TextSize] and
 * [TextFace].
 *
 * Same shape and lifetime on purpose: it is a value the text surfaces *share*, not a copy
 * each of them keeps. The editor, the console, the REPL input and every tab opened later
 * read this object, so one answer from the settings dialog reaches all of them.
 *
 * Off by default, like IDLE's `font-bold = 0`. A sans/mono face's bold is the same width as
 * its regular weight (ADR-0054 note), so turning it on moves no columns and no line height.
 *
 * [settings] is optional for the same reason as [TextSize]'s: without a store the weight
 * lives as long as the window, which is what a test and `--acceptance` need.
 */
class TextBold(
    private val settings: Settings? = null,
    initial: Boolean = stored(settings)
) {

    /** Current weight; changed only through [set]. */
    var enabled: Boolean = initial
        private set

    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    /** Applies and remembers [value]; returns the switch actually in effect. */
    fun set(value: Boolean): Boolean {
        if (value == enabled) return enabled
        enabled = value
        settings?.put(KEY, value.toString())
        listeners.forEach { listener ->
            // One surface that cannot change weight must not leave the others behind.
            runCatching { listener(value) }.onFailure { failure ->
                Log.write("[text-bold] a listener failed: ${failure::class.java.name}: ${failure.message}")
            }
        }
        return enabled
    }

    /** Called with the new weight after every real change; returns the unsubscribe handle. */
    fun onChange(listener: (Boolean) -> Unit): () -> Unit {
        listeners += listener
        return { listeners.remove(listener) }
    }

    /** Test seam: a closed text surface must not stay in the shared list. */
    internal fun listenerCount(): Int = listeners.size

    companion object {
        const val KEY = "text.bold"

        private fun stored(settings: Settings?): Boolean =
            settings?.get(KEY)?.toBooleanStrictOrNull() ?: false
    }
}
