package ktsidle.app

import javax.swing.SwingUtilities

/** Run [block] on the Swing event thread: inline when already there, queued otherwise. */
internal fun runOnEdt(block: () -> Unit) {
    if (SwingUtilities.isEventDispatchThread()) block() else SwingUtilities.invokeLater(block)
}
