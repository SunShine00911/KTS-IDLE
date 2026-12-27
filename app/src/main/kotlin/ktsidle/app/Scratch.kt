package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import java.io.File
import java.io.IOException

/**
 * The file an untitled document runs from (ADR-0032).
 *
 * A run needs a real path because `__FILE__` has to point somewhere (ADR-0024), but asking
 * for a file name before the first F5 makes "try one line" cost a Save As dialog. So an
 * untitled document runs through one fixed scratch file: the text goes to disk, `__FILE__`
 * points at it, and nothing is bound to the tab — Save As still decides what the document
 * really is.
 *
 * One file for every untitled document, not one per tab: the path is what the session is
 * keyed on, so a second scratch file would reset the session every time the user opened a
 * new untitled tab. The cost is that two untitled tabs share a path; each run writes its own
 * text first, so the script on disk is always the one being run.
 */
internal object Scratch {

    const val FILE_NAME = "temp.kts"

    private const val DIRECTORY = ".kts-idle"

    /** The directory the scratch file — and the instance lock of ADR-0034 — live in. */
    fun directory(home: File): File = File(home, DIRECTORY)

    fun file(home: File): File = File(directory(home), FILE_NAME)

    /**
     * Writes [source] and returns the path to run. Throws when the disk refuses — the caller
     * falls back to asking for a real file rather than running from a path that is not there.
     */
    fun write(source: String, home: File, text: AppText = UiText.current): File {
        val target = file(home)
        val parent = target.parentFile ?: throw IOException(text.format("scratch.noParent", target.path))
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException(text.format("scratch.mkdirFailed", parent.path))
        ScriptFiles.writeAtomically(target, source, text = text)
        return target
    }

    /**
     * Startup cleanup under the instance lock (ADR-0063): stale save temps, plus the fixed
     * scratch file a crash or a busy exit may have left behind. Other files in `.kts-idle`
     * (the instance lock, a sibling someone put there) are not scratch residue.
     */
    fun sweepLeftovers(home: File) {
        ScriptFiles.sweepTemps(directory(home), minAgeMs = 0)
        discard(file(home))
    }

    /**
     * Removes a scratch file this window wrote, and the directory with it when nothing else is
     * left in there (ADR-0033). Best effort on purpose: cleanup runs while a window is closing,
     * where a locked file or a read-only home must not turn into a dialog nobody can act on.
     *
     * The directory check is by name, not by "is it empty": a `.kts-idle` holding anything else
     * is somebody else's, and the file itself is deleted either way. A file or directory that
     * refuses to go — or a failure while asking — leaves a log line (ADR-0070) and nothing else.
     */
    fun discard(file: File) {
        try {
            if (file.isFile && !file.delete() && file.exists()) {
                AppLog.write("[scratch] could not delete ${file.path}")
            }
            val parent = file.parentFile
            if (parent != null && parent.name == DIRECTORY && parent.list()?.isEmpty() == true) {
                if (!parent.delete() && parent.exists()) {
                    AppLog.write("[scratch] could not delete ${parent.path}")
                }
            }
        } catch (failure: Throwable) {
            AppLog.report("scratch cleanup failed", failure)
        }
    }
}
