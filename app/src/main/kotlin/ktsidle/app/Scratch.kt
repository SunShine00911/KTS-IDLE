package ktsidle.app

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

    fun file(home: File): File = File(File(home, DIRECTORY), FILE_NAME)

    /**
     * Writes [source] and returns the path to run. Throws when the disk refuses — the caller
     * falls back to asking for a real file rather than running from a path that is not there.
     */
    fun write(source: String, home: File): File {
        val target = file(home)
        val parent = target.parentFile ?: throw IOException("${target.path} 没有父目录")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("无法创建目录：${parent.path}")
        ScriptFiles.writeAtomically(target, source)
        return target
    }
}
