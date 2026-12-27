package ktsidle.app

import ktsidle.core.i18n.AppLanguage
import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.LanguagePreference
import ktsidle.core.i18n.CoreText
import ktsidle.app.ui.TextBold
import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import ktsidle.core.KtsSession
import java.awt.Dimension
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.event.WindowFocusListener
import java.io.File
import java.util.Locale
import javax.swing.JFrame

/** The single application window (ADR-0015): menu bar, editor, console, status bar. */
class IdleFrame(session: KtsSession, settings: Settings = PrefsSettings) : JFrame() {

    /**
     * The one place the remembered settings are connected to disk (ADR-0043, ADR-0045). Every
     * window-level preference — font family and size, line numbers, indent width, trim on save
     * — reads and writes this one store. Everywhere else — tests, `--acceptance` — the panel
     * gets an in-memory one, so nothing writes the real registry behind the user's back.
     */
    private val language: AppLanguage = LanguagePreference(settings).resolve().also {
        CoreText.language = it
        // Widgets built without an explicit label table read UiText.current, which follows
        // Locale.getDefault(); aligning it keeps the whole window on one language.
        Locale.setDefault(it.locale)
    }

    val panel = KtsIdlePanel(
        session,
        runArguments = RunArguments(settings),
        standardInput = StandardInput(settings),
        recentFiles = RecentFiles(settings),
        textSize = TextSize(settings),
        textFace = TextFace(settings),
        textBold = TextBold(settings),
        editorPreferences = EditorPreferences(settings),
        searchPreferences = SearchPreferences(settings),
        dialogDirectories = DialogDirectories(settings),
        labels = AppText(language),
        languagePreference = LanguagePreference(settings)
    )

    init {
        title = panel.documentTitle()
        jMenuBar = panel.menuBar
        contentPane.add(panel)
        defaultCloseOperation = DO_NOTHING_ON_CLOSE
        panel.onTitleChanged = { title = it }
        // A save can be deferred while a quit waits for it (ADR-0058); the panel says when
        // the close may proceed, both for an immediate quit and for a deferred one.
        panel.onCloseReady = { dispose() }

        addWindowListener(object : WindowAdapter() {
            override fun windowClosing(e: WindowEvent) {
                // A run in flight, then any unsaved tab; any cancel keeps the window open
                // and everything in it untouched (ADR-0025, ticket v4-02).
                panel.confirmQuit()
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

    /**
     * A request handed over by a second launch (ADR-0034): open the script it named, then
     * come forward. The click was meant for *this* window, so raising it is part of the job,
     * not an extra.
     */
    fun accept(command: String) {
        Instance.pathIn(command)?.let { path -> openHandedOver(File(path)) }
        bringToFront()
    }

    /** A handed-over path may be gone by the time the request arrives; say so, do not throw. */
    private fun openHandedOver(file: File) {
        if (file.isFile) open(file) else panel.say(AppText(language).format("frame.cannotOpen", file.path))
    }

    private fun bringToFront() {
        if (extendedState and ICONIFIED != 0) extendedState = extendedState and ICONIFIED.inv()
        toFront()
        requestFocus()
        // Windows refuses a background process's request to come forward; a momentary
        // always-on-top is the one portable way round it, and the user did just click us.
        isAlwaysOnTop = true
        isAlwaysOnTop = false
    }
}
