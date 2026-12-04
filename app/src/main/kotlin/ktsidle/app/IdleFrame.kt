package ktsidle.app

import ktsidle.core.KtsSession
import java.awt.Dimension
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.io.File
import javax.swing.JFrame

/** The single application window (ADR-0015): menu bar, editor, console, status bar. */
class IdleFrame(session: KtsSession) : JFrame() {

    val panel = KtsIdlePanel(session)

    init {
        title = panel.documentTitle()
        jMenuBar = panel.menuBar
        contentPane.add(panel)
        defaultCloseOperation = DO_NOTHING_ON_CLOSE
        panel.onTitleChanged = { title = it }

        addWindowListener(object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent) {
                // Any cancel keeps the window open and the tabs untouched (ADR-0025).
                if (panel.confirmCloseAll()) dispose()
            }
        })

        // A file can be edited elsewhere while this window is in the background; the moment
        // it comes back is the earliest honest chance to say so (ticket 10).
        addWindowFocusListener(object : WindowFocusListener {
            override fun windowGainedFocus(e: WindowEvent) = panel.checkExternalChanges()
            override fun windowLostFocus(e: WindowEvent) = Unit
        })

        minimumSize = Dimension(720, 480)
        setSize(1120, 720)
        setLocationRelativeTo(null)
    }

    fun open(file: File) = panel.loadScript(file)
}
