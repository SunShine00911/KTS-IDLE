package ktsidle.app.ui

import ktsidle.app.Settings
import ktsidle.core.Log
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The window's one body-text size, in points (ADR-0043).
 *
 * It is a value the text surfaces *share*, not a copy each of them keeps. The editor, the
 * console, the REPL input and every tab opened later all read this object, so zooming
 * anywhere moves all of them and a new tab cannot open at a size the user has already left
 * behind.
 *
 * [settings] is optional on purpose: without a store the size lives as long as the window,
 * which is what a test wants and what `--acceptance` needs (it must not write the real
 * registry). The real window passes `PrefsSettings`, so the size survives a restart.
 */
class TextSize(
    private val settings: Settings? = null,
    initial: Int = stored(settings)
) {

    /** Current body size; changed only through [set], [adjust] and [reset]. */
    var size: Int = initial.coerceIn(MIN, MAX)
        private set

    /** Size for the surfaces one point under the body text: console and REPL input. */
    val secondary: Int get() = (size - 1).coerceAtLeast(MIN - 1)

    private val listeners = CopyOnWriteArrayList<(Int) -> Unit>()

    /**
     * Applies and remembers [value], clamped to a readable range; returns the size actually
     * in effect, so a caller can tell a clamped no-op from a step.
     */
    fun set(value: Int): Int {
        val next = value.coerceIn(MIN, MAX)
        if (next == size) return size
        size = next
        settings?.put(KEY, next.toString())
        listeners.forEach { listener ->
            // One surface that cannot resize must not leave the others at the old size; the
            // log is where such a failure is visible (ADR-0041).
            runCatching { listener(next) }.onFailure { failure ->
                Log.write("[text-size] a listener failed: ${failure::class.java.name}: ${failure.message}")
            }
        }
        return next
    }

    fun adjust(delta: Int): Int = set(size + delta)

    fun reset(): Int = set(DEFAULT)

    /** Called with the new size after every real change; returns the unsubscribe handle. */
    fun onChange(listener: (Int) -> Unit): () -> Unit {
        listeners += listener
        return { listeners.remove(listener) }
    }

    /** Test seam: a closed text surface must not stay in the shared list. */
    internal fun listenerCount(): Int = listeners.size

    companion object {
        const val KEY = "text.size"

        /** The size every surface opened at before this became a setting. */
        const val DEFAULT = 14

        /** Small enough to fit a lot of code, large enough that a step is still readable. */
        const val MIN = 8
        const val MAX = 40

        /**
         * A stored value that is not a number (an older build, a hand-edited registry) falls
         * back to the default instead of refusing to start over a font size.
         */
        private fun stored(settings: Settings?): Int =
            settings?.get(KEY)?.toIntOrNull() ?: DEFAULT
    }
}
