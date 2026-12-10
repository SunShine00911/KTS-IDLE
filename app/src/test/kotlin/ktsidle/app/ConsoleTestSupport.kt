package ktsidle.app

import javax.swing.SwingUtilities

/**
 * Waits until the console's chunk queue has drained, then hands back its text.
 *
 * Appending is queued one chunk per event-loop turn (ADR-0046), so a test that reads the text
 * right after `appendOutput` can catch the console half-written. Shared by the panel and the
 * console suites rather than copied into both.
 */
internal fun settle(console: ConsoleView, timeoutMs: Long = 5_000): String {
    var snapshot = ""
    val deadline = System.currentTimeMillis() + timeoutMs
    while (System.currentTimeMillis() < deadline) {
        onEdt { snapshot = console.text() }
        if (snapshot.count { it == '\n' } > 0) {
            onEdt { }
            val again = onEdt { console.text() }
            if (again == snapshot) return again
            snapshot = again
        }
        Thread.sleep(2)
    }
    return snapshot
}

private fun <T> onEdt(block: () -> T): T {
    if (SwingUtilities.isEventDispatchThread()) return block()
    var outcome: T? = null
    SwingUtilities.invokeAndWait { outcome = block() }
    @Suppress("UNCHECKED_CAST")
    return outcome as T
}
