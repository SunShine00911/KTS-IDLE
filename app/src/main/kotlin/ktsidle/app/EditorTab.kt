package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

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
class EditorTab(
    val editor: ScriptEditor = ScriptEditor(),
    private val text: AppText = UiText.current
) {

    var file: File? = null

    /** The text this tab last wrote to (or read from) [file]. */
    var savedText: String = ""

    /** What [file] looked like when this tab last agreed with it (ticket 10). */
    var lastKnown: FileStamp? = null

    /**
     * The line ending this document is written with (ADR-0038). The buffer only ever holds
     * `\n`; this is what the save path converts to, so editing a CRLF file does not leave it
     * with two conventions.
     */
    var eol: ScriptFiles.Eol = ScriptFiles.Eol.DEFAULT

    /**
     * The encoding this document is written with (ADR-0055). Read and write use the same
     * value: an encoding that only applies to one direction rewrites the file on the first
     * save (GBK and GB18030 disagree on 100 code points), so the tab carries exactly one.
     */
    var encoding: ScriptEncoding = ScriptEncoding.UTF8

    /**
     * The argument line this document was last run with, as the user typed it (ADR-0030).
     *
     * Kept as text, not a parsed list: the dialog has to show the quotes and spaces the
     * user wrote, and parsing twice would also mean two places able to disagree about where
     * an argument ends.
     */
    var runArguments: String = ""

    /**
     * The standard input this document was last run with (ADR-0037).
     *
     * Per document for the same reason the argument line is: it says how *this* script runs.
     * F5 uses it as-is; the dialog edits it. Empty means an empty stream — the script reads
     * EOF instead of waiting on a pipe nobody will ever write to.
     */
    var stdin: String = ""

    /**
     * The path the last run used, when that path is not [file] — an untitled document runs
     * through the scratch file (ADR-0032). Kept separate from [file] so nothing that means
     * "this document is that file" (open dedup, external-change checks, Save As) starts
     * believing an untitled tab is bound to `~/.kts-idle/temp.kts`.
     */
    var runPath: File? = null

    /**
     * The scratch file this document was written to in order to run (ADR-0032), kept so that
     * closing the tab can delete it (ADR-0033). Separate from [runPath]: a document saved
     * *after* a scratch run still borrowed that file, and closing it should clean up.
     */
    var scratchPath: File? = null

    /**
     * Monotonic request numbers for asynchronous file IO on this tab (ADR-0058, ADR-0061).
     * Reads and writes have separate tokens: a reload must never supersede a save that is
     * still in flight, or the save's completion (and every continuation waiting on it) is
     * dropped with no result. Only the latest completion of each kind may commit UI state.
     */
    var readRequest: Long = 0
    var writeRequest: Long = 0

    /** Monotonic request number for scratch writes (ADR-0058); stale completions are dropped. */
    var scratchRequest: Long = 0

    /**
     * Bumped by the panel on every document edit. A reload or reopen captures it at request
     * time and discards its result when it changed meanwhile — reading is asynchronous, and
     * applying an older read over newer typing would throw edits away (ADR-0058).
     */
    var editRevision: Long = 0

    /**
     * Whether a stack frame or diagnostic in [path] came from this tab's last run. Only the
     * scratch path qualifies; a saved document answers through [isBoundTo] already.
     */
    fun ranFrom(path: String): Boolean =
        file == null && runPath?.let { PathIdentity.same(it.path, path) } == true

    val isDirty: Boolean
        get() = editor.textLength() != savedText.length || editor.text() != savedText

    val displayName: String get() = file?.name ?: text["tab.untitled"]

    /** Tab label: `*` for unsaved edits, truncated because a tab is not a path display. */
    fun tabTitle(limit: Int = TITLE_LIMIT): String {
        val name = displayName
        val short = if (name.length <= limit) name else name.take(limit - 1) + "…"
        return if (isDirty) "* $short" else short
    }

    fun tooltip(): String = file?.absolutePath ?: text["tab.untitledTooltip"]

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

    private companion object {
        const val TITLE_LIMIT = 20
    }
}
