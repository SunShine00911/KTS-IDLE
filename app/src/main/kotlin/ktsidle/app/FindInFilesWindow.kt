package ktsidle.app

import java.awt.Dimension
import java.awt.Window
import java.awt.event.KeyEvent
import java.io.File
import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import javax.swing.JDialog
import javax.swing.KeyStroke
import ktsidle.app.ui.bindWindowKey

/**
 * Ticket 01: the "search every file here" window (IDLE's Find in Files).
 *
 * Modeless on purpose — a modal dialog would freeze the editor behind it, and half of what one
 * does with a search result is look at the code while the list stays up.
 *
 * The controls and the search moved to [FindInFilesPanel] (v13-03) so they are testable
 * without a display; this class keeps the dialog chrome only.
 */
internal class FindInFilesWindow(
    owner: Window?,
    seed: FindInFilesRequest,
    preferences: SearchPreferences,
    onOpen: (FileHit) -> Unit,
    labels: AppText = UiText.current
) : JDialog(owner, labels["files.findTitle"], ModalityType.MODELESS) {

    private val panel = FindInFilesPanel(seed, preferences, onOpen, labels)

    init {
        contentPane.add(panel)
        // Hide rather than dispose: the panel and its one lazy search worker stay reusable
        // for the next Alt+F3. Real disposal (owner closing) still runs panel.close().
        defaultCloseOperation = javax.swing.WindowConstants.HIDE_ON_CLOSE
        rootPane.defaultButton = panel.searchButton
        closeOnEscape()
        minimumSize = Dimension(560, 380)
        setSize(680, 460)
        setLocationRelativeTo(owner)
        panel.focusQuery()
    }

    /** Where a search starts from; also what the tests read back to assert the prefill. */
    internal data class FindInFilesRequest(
        val directory: File,
        val glob: String,
        val query: String,
        val caseSensitive: Boolean = false,
        val wholeWord: Boolean = false,
        val regex: Boolean = false,
        /** The subdirectory box; off by default, as in IDLE (v8-02). */
        val recurse: Boolean = false
    )

    /** Reopens this one window on fresh seeds instead of creating a second dialog. */
    internal fun reopen(seed: FindInFilesRequest) {
        panel.reseed(seed)
        isVisible = true
        toFront()
        panel.focusQuery()
    }

    /** Esc closes; the listener lives on the root pane so it works from any field. */
    private fun closeOnEscape() {
        rootPane.bindWindowKey(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "ktsidle.close") {
            panel.abort()
            isVisible = false
        }
    }

    override fun dispose() {
        panel.close()
        super.dispose()
    }
}
