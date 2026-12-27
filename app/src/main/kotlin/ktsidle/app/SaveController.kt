package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import java.io.File

/**
 * Outcome of one save request. [SAVED_ELSEWHERE] is a completed save through Save As — the
 * tab is clean and rebound, so callers must not treat it as a cancellation.
 */
internal enum class WriteResult { WRITTEN, SAVED_ELSEWHERE, CANCELLED }

/** What to do when an idle tab's file changed on disk. */
internal enum class ExternalChangeChoice { RELOAD, KEEP }

/** What to do when an idle tab's file no longer exists (ticket 34). */
internal enum class DeletedChoice { CLOSE, SAVE_AS, KEEP }

/** A save captured on the event thread, waiting for its background write to land (ADR-0058). */
private data class PendingWrite(
    val tab: EditorTab,
    val request: Long,
    val target: File,
    val encoding: ScriptEncoding,
    val original: String,
    val diskText: String,
    val previousStatus: String,
    val savingStatus: String
)

/**
 * What a save continuation receives (ADR-0063): the outcome and the LF text that actually
 * reached disk, so a resumed run executes the snapshot instead of re-reading the buffer.
 * [snapshot] is null when the save was cancelled or failed.
 */
internal data class SaveDelivery(val outcome: WriteResult, val snapshot: String?)

/**
 * Window-side seams the save flows ask for. Each one is read on call, never captured: tests
 * reassign the panel's `internal var` seams after construction, and a value captured at
 * wiring time would silently keep the old prompt.
 */
internal interface SavePrompts {
    fun chooseSaveTarget(current: File?): File?
    fun chooseConsoleTarget(current: File?): File?
    fun overwritePrompt(tab: EditorTab, deleted: Boolean): OverwriteChoice
    fun replacePrompt(target: File, verb: String, shared: Boolean): Boolean
    fun externalChangePrompt(tab: EditorTab): ExternalChangeChoice
    fun fileDeletedPrompt(tab: EditorTab): DeletedChoice
    fun confirmDiscardPrompt(tab: EditorTab): Boolean
    fun reportError(message: String)
}

/**
 * Saving, external-change detection and reloads (ADR-0058 / 0061 / 0067).
 *
 * Apart from [KtsIdlePanel] because the write-continuation table, the in-flight write count
 * and the read/write request guards are one machine: the write that looks superseded from
 * one path is the own-write another path must not mistake for a third party's edit. The
 * panel keeps the actions, the dialogs and the test seams; this class keeps the state and
 * asks the panel for the rest through constructor callbacks. It holds no panel reference.
 */
internal class SaveController(
    private val tabs: TabSet,
    private val documentIo: DocumentIo,
    private val currentTab: () -> EditorTab,
    private val status: (String) -> Unit,
    private val statusNow: () -> String,
    private val prompts: SavePrompts,
    private val labels: AppText = UiText.current,
    private val trimOnSave: () -> Boolean = { false },
    /** Title strip refresh after a commit or a reload. */
    private val refreshChrome: () -> Unit = {},
    /** Recent-files bookkeeping after a landed write. */
    private val rememberRecent: (File) -> Unit = {},
    /**
     * After a save committed: remember the document's argument line on a rebind and arm the
     * session for the file (the panel's `controller.prepare`, ADR-0024 / 0026 / 0030).
     */
    private val armSession: (EditorTab, File, Boolean) -> Unit = { _, _, _ -> },
    private val closeTab: (EditorTab) -> Unit = {},
    private val select: (EditorTab) -> Unit = {},
    private val consoleText: () -> String = { "" }
) {

    /** Callbacks waiting on each tab's latest save (a newer request carries them forward). */
    private val saveCallbacks = mutableMapOf<EditorTab, MutableList<(SaveDelivery) -> Unit>>()

    /**
     * Writes currently in flight per tab (ADR-0061). While a write runs the disk is changing
     * because of *this* window: focus checks and overwrite checks against lastKnown would
     * mistake our own write for someone else's edit.
     */
    private val writesInFlight = mutableMapOf<EditorTab, Int>()

    /** What the IO thread returns after a save: the atomicity outcome and the new stamp. */
    private data class SaveDone(val outcome: SaveOutcome, val stamp: FileStamp?)

    fun saveDocument(tab: EditorTab, onDone: (SaveDelivery) -> Unit) {
        val file = tab.file
        if (file == null) saveDocumentAs(tab, onDone = onDone) else writeTo(tab, file, tab.encoding, onDone)
    }

    fun saveDocumentAs(
        tab: EditorTab,
        encoding: ScriptEncoding = tab.encoding,
        onDone: (SaveDelivery) -> Unit
    ) {
        val chosen = prompts.chooseSaveTarget(tab.file)
        if (chosen == null) onDone(SaveDelivery(WriteResult.CANCELLED, null))
        else writeTo(tab, ScriptFiles.withKtsExtension(chosen), encoding, onDone)
    }

    /**
     * Writes [tab] into [target] (ADR-0058). Prompts and snapshotting happen on the event
     * thread; only [ScriptFiles.writeAtomically] and the stamp run on `kts-io`. The
     * completion commits on the event thread and [onDone] always runs there too.
     *
     * [encoding] defaults to the tab's own, which is what a plain save must use: a file that
     * was read as GB18030 goes back as GB18030 (ADR-0055). Only 「转存为 UTF-8」 passes
     * something else. A completion that is no longer the tab's latest request does not touch
     * the window and does not call its own [onDone]: its write did land, but a newer request
     * owns the tab's state — and when that newer request finishes, it delivers [onDone] with
     * its result together with every other continuation waiting on the same tab (ADR-0060).
     */
    fun writeTo(
        tab: EditorTab,
        target: File,
        encoding: ScriptEncoding = tab.encoding,
        onDone: (SaveDelivery) -> Unit
    ) {
        confirmOverwrite(tab, target, encoding) { handled ->
            if (handled == null) beginWrite(tab, target, encoding, onDone) else onDone(handled)
        }
    }

    private fun beginWrite(tab: EditorTab, target: File, encoding: ScriptEncoding, onDone: (SaveDelivery) -> Unit) {
        // A new path is a new file's worth of risk: the chooser in save mode does not ask,
        // so a Save As onto yesterday's copy would replace it without a word (ticket v4-01).
        if (!confirmReplace(tab, target, labels["panel.saveDialogVerb"])) {
            onDone(SaveDelivery(WriteResult.CANCELLED, null))
            return
        }
        // Continuations pile up behind the latest request: if a newer save supersedes this
        // one, its completion delivers every waiting callback once the latest result lands.
        saveCallbacks.getOrPut(tab) { mutableListOf() } += onDone
        // Strip before writing, not while writing: the document has to change so one Ctrl+Z
        // can put the spaces back (ticket 05).
        if (trimOnSave()) tab.editor.trimTrailingWhitespace()
        // ADR-0038: the file ends with a line break. What gets written is decided here, but
        // the buffer only catches up after the write succeeded — a failed save must not
        // leave the document modified, and typing during the write must not be overwritten.
        val original = tab.editor.text()
        val diskText = if (original.endsWith("\n")) original else original + "\n"
        val eol = tab.eol
        val request = nextWriteRequest(tab)
        val saving = labels.format("panel.saving", target.name)
        val pending = PendingWrite(tab, request, target, encoding, original, diskText, statusNow(), saving)
        status(saving)
        writesInFlight[tab] = (writesInFlight[tab] ?: 0) + 1
        documentIo.submit({
            val outcome = ScriptFiles.writeAtomically(target, diskText, eol, encoding, labels)
            SaveDone(outcome, ScriptFiles.stamp(target))
        }) { result ->
            commitWrite(pending, result)
        }
    }

    private fun commitWrite(pending: PendingWrite, result: Result<SaveDone>) {
        val tab = pending.tab
        val target = pending.target
        endWrite(tab)
        // A superseded write still landed on disk, but a newer write owns the tab: its
        // completion delivers every continuation, so waiting callers never hang. Read tokens
        // are separate, so a reload during a save cannot make the save look superseded.
        if (tab.writeRequest != pending.request) return
        val done = result.getOrNull()
        if (tabs.indexOf(tab) < 0) {
            // The user closed the tab while its write was landing. A success just leaves the
            // old status; a failure must not disappear because there is no tab left to attach
            // it to — record it and put a visible reason in the status bar (ADR-0069).
            if (done == null) {
                val failure = asFailure(result)
                AppLog.report("save failed after tab closed", failure)
                status(
                    labels.format("panel.writeFailed", labels["panel.saveVerb"], failure.message ?: labels["panel.unknownFailure"])
                )
            } else {
                restoreIfStill(pending.savingStatus, pending.previousStatus)
            }
            deliverSave(tab, WriteResult.CANCELLED, null)
            return
        }
        if (done == null) {
            try {
                reportWriteFailure(labels["panel.saveVerb"], labels["panel.saveVerb"], target, asFailure(result))
            } finally {
                deliverSave(tab, WriteResult.CANCELLED, null)
            }
            return
        }
        // Asked before the write binds the tab to `target`: a first save or a Save As moves
        // the document to a new path, and its argument line has to move with it (ADR-0030).
        val rebinding = !tab.isBoundTo(target)
        try {
            val unchanged = tab.editor.text() == pending.original
            if (pending.diskText != pending.original && unchanged) tab.editor.ensureTrailingNewline()
            tab.file = target
            tab.encoding = pending.encoding
            tab.savedText = pending.diskText
            tab.lastKnown = done.stamp
            refreshChrome()
            status(wrote(labels["panel.saved"], target, done.outcome))
            rememberRecent(target)
            armSession(tab, target, rebinding)
        } finally {
            // A failure in a side effect above must not strand every continuation waiting on
            // this save (run/check/close/new): the file did land, so they still get the result.
            deliverSave(tab, WriteResult.WRITTEN, pending.diskText)
        }
    }

    private fun endWrite(tab: EditorTab) {
        val left = (writesInFlight[tab] ?: 1) - 1
        if (left <= 0) writesInFlight.remove(tab) else writesInFlight[tab] = left
    }

    /** Hands the one landed result to every continuation waiting on [tab]'s latest save. */
    private fun deliverSave(tab: EditorTab, outcome: WriteResult, snapshot: String?) {
        val delivery = SaveDelivery(outcome, snapshot)
        saveCallbacks.remove(tab)?.forEach { callback ->
            // One broken continuation is a bug in that action, not a reason to abandon the
            // other actions that were waiting on the same save (ADR-0069).
            runCatching { callback(delivery) }.onFailure { failure ->
                AppLog.report("save continuation failed", failure)
            }
        }
    }

    private fun asFailure(result: Result<*>): Exception {
        val failure = result.exceptionOrNull()
        return failure as? Exception ?: Exception(failure?.message ?: labels["panel.unknownFailure"], failure)
    }

    /**
     * Before overwriting, checks whether someone else wrote the file since this tab read it.
     * Only for the tab's own file: saving to a fresh path cannot destroy another version.
     *
     * The continuation receives null when the write may go ahead, or the final delivery
     * when this check already finished the save (cancelled, or handled through Save As).
     */
    private fun confirmOverwrite(
        tab: EditorTab,
        target: File,
        encoding: ScriptEncoding,
        onDone: (SaveDelivery?) -> Unit
    ) {
        if (!tab.isBoundTo(target)) {
            onDone(null)
            return
        }
        // Our own write is in flight (or just landed while its completion waits for the
        // EDT): the new stamp on disk is this window's, not a third party's.
        if ((writesInFlight[tab] ?: 0) > 0) {
            onDone(null)
            return
        }
        val known = tab.lastKnown
        if (known == null) {
            onDone(null)
            return
        }
        val now = ScriptFiles.stamp(target)
        if (now == known) {
            onDone(null)
            return
        }
        when (prompts.overwritePrompt(tab, now == null)) {
            OverwriteChoice.OVERWRITE -> onDone(null)
            OverwriteChoice.DISCARD -> onDone(SaveDelivery(WriteResult.CANCELLED, null))
            OverwriteChoice.SAVE_AS -> {
                // The save happened through the other path; this call must not write again.
                // The requested encoding travels with it: 「转存为 UTF-8」 then Save As must
                // still convert, not quietly write the old encoding to the new file.
                saveDocumentAs(tab, encoding) { saved ->
                    val outcome = if (saved.outcome == WriteResult.CANCELLED) {
                        WriteResult.CANCELLED
                    } else {
                        WriteResult.SAVED_ELSEWHERE
                    }
                    onDone(SaveDelivery(outcome, saved.snapshot))
                }
            }
        }
    }

    /**
     * Before writing to a path that is **not** this tab's file, asks when a file is already
     * there (ticket v4-01).
     *
     * `confirmOverwrite` answers the "someone changed my file" question and only for the
     * bound path; this answers "is this a file at all". The chooser in save mode is no help:
     * Swing's `JFileChooser` returns a `File` without checking, unlike the native dialog.
     *
     * [verb] names the action so the same dialog can serve Save As and Save Copy As without
     * pretending they are the same thing.
     */
    private fun confirmReplace(tab: EditorTab, target: File, verb: String): Boolean {
        if (tab.isBoundTo(target)) return true
        if (!target.exists()) return true
        val shared = tabs.all().any { it !== tab && it.isBoundTo(target) }
        return prompts.replacePrompt(target, verb, shared)
    }

    /**
     * What the status bar says after a write succeeded: the verb, the file, and whether the
     * rename could be atomic (a filesystem that cannot rename says so instead of pretending).
     */
    private fun wrote(verb: String, target: File, outcome: SaveOutcome): String =
        "$verb ${target.name}" + if (outcome.atomic) "" else labels["panel.noAtomicSupport"]

    /**
     * A failed write, said twice on purpose: one line in the status bar, one dialog.
     *
     * [statusVerb] is what the action is called from the user's side ("保存"/"复制"), and
     * [dialogVerb] is what was done to the file ("保存"/"写入") — the two sentences have
     * always read that way, and this keeps both while deleting the copy-paste.
     */
    private fun reportWriteFailure(statusVerb: String, dialogVerb: String, target: File, failure: Exception) {
        val reason = failure.message ?: labels["panel.unknownFailure"]
        status(labels.format("panel.writeFailed", statusVerb, reason))
        prompts.reportError(labels.format("panel.cannotWrite", dialogVerb, target.name, reason))
    }

    /** `Save Copy As`: writes the text elsewhere and leaves the tab bound to its own file. */
    fun saveCopyAs() {
        val tab = currentTab()
        val chosen = prompts.chooseSaveTarget(tab.file) ?: return
        val target = ScriptFiles.withKtsExtension(chosen)
        if (!confirmReplace(tab, target, labels["panel.saveCopyVerb"])) return
        val source = tab.editor.text()
        val eol = tab.eol
        val encoding = tab.encoding
        status(labels.format("panel.saving", target.name))
        documentIo.submit({ ScriptFiles.writeAtomically(target, source, eol, encoding, labels) }) { result ->
            val outcome = result.getOrNull()
            if (outcome == null) {
                reportWriteFailure(labels["panel.copyVerb"], labels["panel.writeVerb"], target, asFailure(result))
                return@submit
            }
            status(wrote(labels["panel.copyTo"], target, outcome))
            rememberRecent(target)
        }
    }

    /**
     * Saves everything the console holds — folded middles included — as plain text
     * (ticket v4-04). The text goes out verbatim: it is a transcript, not a script, so
     * neither ADR-0038's trailing line break nor line-ending conversion applies.
     */
    fun saveConsoleAs() {
        val target = prompts.chooseConsoleTarget(currentTab().file) ?: return
        if (target.exists() && !prompts.replacePrompt(target, labels["panel.saveConsoleDialogVerb"], false)) return
        val transcript = consoleText()
        status(labels.format("panel.saving", target.name))
        documentIo.submit({ ScriptFiles.writeAtomically(target, transcript, text = labels) }) { result ->
            val outcome = result.getOrNull()
            if (outcome == null) {
                reportWriteFailure(labels["panel.saveVerb"], labels["panel.writeVerb"], target, asFailure(result))
                return@submit
            }
            status(wrote(labels["panel.consoleSaved"], target, outcome))
        }
    }

    // ---- external changes (ticket 10) ---------------------------------------

    /** Called when the window regains focus: the file may have changed while we were away. */
    fun checkExternalChanges() = checkExternalChange(currentTab())

    fun checkExternalChange(tab: EditorTab) {
        if (tabs.indexOf(tab) < 0) return
        // Our own save is still landing: the disk is ahead of lastKnown by design (ADR-0061).
        if ((writesInFlight[tab] ?: 0) > 0) return
        val file = tab.file ?: return
        val known = tab.lastKnown ?: return
        val now = ScriptFiles.stamp(file)
        if (now == null) {
            // The file is gone (deleted or renamed behind the window). Saying nothing would
            // let the next Ctrl+S silently recreate it (ticket 34).
            when (prompts.fileDeletedPrompt(tab)) {
                DeletedChoice.CLOSE -> closeTab(tab)
                DeletedChoice.SAVE_AS -> {
                    select(tab)
                    if (tabs.indexOf(tab) >= 0) saveDocumentAs(tab) { }
                }
                // Keeping the buffer means the question is settled: ask again only after the
                // user saves, which is the point where the file gets recreated.
                DeletedChoice.KEEP -> tab.lastKnown = null
            }
            return
        }
        if (now == known) return
        when (prompts.externalChangePrompt(tab)) {
            ExternalChangeChoice.RELOAD -> reload(tab)
            // The user's buffer wins. Remember the disk state so the question is asked once.
            ExternalChangeChoice.KEEP -> tab.lastKnown = now
        }
    }

    private fun nextReadRequest(tab: EditorTab): Long {
        tab.readRequest += 1
        return tab.readRequest
    }

    private fun nextWriteRequest(tab: EditorTab): Long {
        tab.writeRequest += 1
        return tab.writeRequest
    }

    private fun reload(tab: EditorTab) {
        val file = tab.file ?: return
        // Reloading is destructive on its own terms, so a dirty buffer gets its own question
        // instead of being folded into the three-way prompt above.
        if (tab.isDirty && !prompts.confirmDiscardPrompt(tab)) return
        val request = nextReadRequest(tab)
        val revision = tab.editRevision
        val before = statusNow()
        val opening = labels.format("panel.opening", file.name)
        status(opening)
        // The tab already decided how to read this file; re-probing would silently change
        // that decision, and a GB18030 document would need the question again (ADR-0055).
        // Captured now: the worker only sees the snapshot, never a live tab field (ADR-0058).
        val encoding = tab.encoding
        documentIo.submit({ ScriptFiles.load(file, encoding, labels) }) { result ->
            if (tabs.indexOf(tab) < 0 || tab.readRequest != request) {
                restoreIfStill(opening, before)
                return@submit
            }
            if (tab.editRevision != revision) {
                // Typing during the read wins: applying an older snapshot would discard it.
                restoreIfStill(opening, before)
                return@submit
            }
            val loaded = result.getOrNull()
            if (loaded == null) {
                val failure = result.exceptionOrNull()
                restoreIfStill(opening, before)
                prompts.reportError(
                    labels.format("panel.cannotReload", file.name, failure?.message ?: labels["panel.unknownFailure"])
                )
                return@submit
            }
            applyReloaded(tab, file, loaded)
        }
    }

    /** Leaves a status line set by another action alone; only an abandoned "opening" is undone. */
    private fun restoreIfStill(opening: String, before: String) {
        if (statusNow() == opening) status(before)
    }

    private fun applyReloaded(tab: EditorTab, file: File, loaded: LoadedScript) {
        val source = loaded.text
        tab.eol = loaded.eol
        tab.encoding = loaded.encoding
        tab.editor.setText(source)
        tab.savedText = source
        tab.lastKnown = loaded.stamp
        refreshChrome()
        status(
            labels.format("panel.reloaded", file.name, loaded.encoding.label) + if (loaded.mixedEol) {
                labels.format("panel.mixedEol", loaded.eol.name)
            } else {
                ""
            }
        )
    }

    /**
     * ADR-0055: re-read the file's bytes under [encoding]. This changes the *interpretation*
     * and writes nothing, which is what makes it safe to try: a wrong guess costs a click, not
     * the file. The caller has already asked about unsaved edits, because the buffer is
     * replaced.
     */
    fun reopen(tab: EditorTab, encoding: ScriptEncoding) {
        val file = tab.file ?: return
        val request = nextReadRequest(tab)
        val revision = tab.editRevision
        val before = statusNow()
        val opening = labels.format("panel.opening", file.name)
        status(opening)
        documentIo.submit({ ScriptFiles.load(file, encoding, labels) }) { result ->
            if (tabs.indexOf(tab) < 0 || tab.readRequest != request) {
                restoreIfStill(opening, before)
                return@submit
            }
            if (tab.editRevision != revision) {
                restoreIfStill(opening, before)
                return@submit
            }
            val loaded = result.getOrNull()
            if (loaded == null) {
                val failure = result.exceptionOrNull()
                status(labels.format("panel.cannotReopenEncoding", encoding.label, file.name))
                prompts.reportError(
                    labels.format(
                        "panel.cannotReopenEncodingReason",
                        encoding.label,
                        file.name,
                        failure?.message ?: labels["panel.unknownFailure"]
                    )
                )
                return@submit
            }
            tab.encoding = loaded.encoding
            tab.eol = loaded.eol
            tab.editor.setText(loaded.text)
            tab.savedText = loaded.text
            tab.lastKnown = loaded.stamp
            refreshChrome()
            status(openStatusLine(file, loaded, labels))
        }
    }
}

/**
 * What the status bar says after an open: the encoding the tab decided on, and mixed line
 * endings. Both are "the save will write something you did not type", and the status bar is
 * the only place either can be seen before it happens (ADR-0038, ADR-0055).
 */
internal fun openStatusLine(file: File, loaded: LoadedScript, labels: AppText): String = buildString {
    append(labels.format("panel.openedStatus", file.name, loaded.encoding.label))
    if (loaded.mixedEol) append(labels.format("panel.mixedEol", loaded.eol.name))
}
