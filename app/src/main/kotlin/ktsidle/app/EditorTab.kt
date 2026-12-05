package ktsidle.app

import ktsidle.app.editor.ScriptEditor
import ktsidle.core.PathIdentity
import java.io.File

/**
 * One open document: the editor, the file it is bound to, and the text that file had the
 * last time this tab agreed with disk (ADR-0025).
 *
 * `savedText` is a snapshot, not a read of the file. ADR-0015 compared the buffer to disk,
 * which cannot answer "did the user edit this" — a file changed behind the window would
 * silently make a clean tab look dirty, and an undo back to the saved text would look dirty
 * only if the disk happened to match. Comparing against a snapshot answers exactly one
 * question, and it is the one the `*` marker is about.
 *
 * File binding lives here rather than inside [ScriptEditor]: the editor stays a text
 * surface, so each tab gets its own undo history, caret and error marks for free.
 */
class EditorTab(val editor: ScriptEditor = ScriptEditor()) {

    var file: File? = null

    /** The text this tab last wrote to (or read from) [file]. */
    var savedText: String = ""

    /** What [file] looked like when this tab last agreed with it (ticket 10). */
    var lastKnown: FileStamp? = null

    /**
     * The argument line this document was last run with, as the user typed it (ADR-0030).
     *
     * Kept as text, not a parsed list: the dialog has to show the quotes and spaces the
     * user wrote, and parsing twice would also mean two places able to disagree about where
     * an argument ends.
     */
    var runArguments: String = ""

    val isDirty: Boolean get() = editor.text() != savedText

    val displayName: String get() = file?.name ?: UNTITLED

    /** Tab label: `*` for unsaved edits, truncated because a tab is not a path display. */
    fun tabTitle(limit: Int = TITLE_LIMIT): String {
        val name = displayName
        val short = if (name.length <= limit) name else name.take(limit - 1) + "…"
        return if (isDirty) "* $short" else short
    }

    fun tooltip(): String = file?.absolutePath ?: "$UNTITLED（尚未保存）"

    /**
     * Whether this tab is bound to [other], using the same identity the core compares run
     * contexts with (ticket 24). A plain `absolutePath ==` would open `C:\Demo.kts` and
     * `c:\demo.kts` as two tabs that can drift apart.
     */
    fun isBoundTo(other: File): Boolean =
        file?.let { PathIdentity.same(it.absolutePath, other.absolutePath) } == true

    /** Same question for a path that came back from a diagnostic rather than a chooser. */
    fun isBoundTo(path: String): Boolean =
        file?.let { PathIdentity.same(it.absolutePath, path) } == true

    companion object {
        const val UNTITLED = "未命名"
        private const val TITLE_LIMIT = 20
    }
}
