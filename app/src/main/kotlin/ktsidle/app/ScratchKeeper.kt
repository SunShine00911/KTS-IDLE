package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import java.io.File

/**
 * The untitled document's scratch file: writing it, and deleting it once nothing reads it
 * (ADR-0032 / 0033 / 0063 / 0067).
 *
 * Apart from [KtsIdlePanel] because one fixed path is shared by every untitled tab, so
 * everything around it is cross-tab state: the write sequence that tells a newer run from
 * an older completion, the in-flight count that keeps a deletion from pulling the file out
 * from under a compiler, and the queue of paths deferred until the window is idle.
 *
 * The panel keeps the test seam [writeScratch] and the window flags; this class asks for
 * them through lambdas on every call and holds no panel reference.
 */
internal class ScratchKeeper(
    private val documentIo: DocumentIo,
    /** The panel's `scratchProvider` seam, read fresh on each write. */
    private val writeScratch: (String) -> File,
    private val liveTabs: () -> List<EditorTab>,
    private val isBusy: () -> Boolean,
    private val status: (String) -> Unit,
    private val statusNow: () -> String,
    private val labels: AppText = UiText.current,
    private val closeConfirmed: () -> Boolean = { false },
    private val consoleNotice: (String) -> Unit = {},
    private val reportNotice: (String) -> Unit = {}
) {

    /** Scratch paths that could not be deleted yet; retried when the panel becomes idle. */
    private val discards = mutableSetOf<File>()

    /** The scratch path is worth explaining once, not on every F5. */
    private var noticeShown = false

    /** Sequence and in-flight count for scratch writes: the path is shared by every untitled tab. */
    private var sequence = 0L
    private var pending = 0

    /**
     * Writes the untitled document to the scratch path on the IO thread. Null — leaving the
     * caller to fall back to Save As — when the disk refuses, because running from a path
     * that is not there would report `__FILE__` pointing at nothing.
     *
     * Completion hands back both the path and the exact source written (ADR-0063), so the
     * run starts from that snapshot rather than whatever the buffer holds by then.
     */
    fun write(tab: EditorTab, onDone: (File?, String?) -> Unit) {
        val source = tab.editor.text()
        val before = statusNow()
        val request = ++sequence
        tab.scratchRequest = request
        pending++
        val saving = labels.format("panel.saving", Scratch.FILE_NAME)
        status(saving)
        documentIo.submit({ writeScratch(source) }) { result ->
            pending--
            try {
                val target = result.getOrNull()
                // A newer scratch write owns the tab; this completion must not touch its state.
                if (tab.scratchRequest != request) return@submit
                if (liveTabs().indexOf(tab) < 0 || closeConfirmed()) {
                    // The tab closed, or the window is already going away, while the scratch
                    // write was in flight: clean up only when no newer run or live tab is
                    // using the shared path any more (ADR-0033), and never start a run.
                    finishClosed(tab, target, result, saving, before)
                    return@submit
                }
                if (target == null) {
                    val failure = result.exceptionOrNull()
                    val reason = failure?.message ?: failure?.let { it::class.simpleName } ?: labels["panel.unknownFailure"]
                    restoreIfStill(saving, before)
                    reportNotice(labels.format("panel.scratchWriteFailed", reason))
                    onDone(null, null)
                    return@submit
                }
                tab.scratchPath = target
                if (!noticeShown) {
                    noticeShown = true
                    consoleNotice(labels.format("panel.scratchRunNotice", target.path))
                }
                onDone(target, source)
            } finally {
                if (pending == 0) drain()
            }
        }
    }

    /** A scratch write whose tab is gone still finishes its failure report and cleanup (ADR-0069). */
    private fun finishClosed(tab: EditorTab, target: File?, result: Result<File>, saving: String, before: String) {
        if (target == null) {
            val failure = result.exceptionOrNull()
            val reason = failure?.message ?: failure?.let { it::class.simpleName } ?: labels["panel.unknownFailure"]
            AppLog.report("scratch write failed after tab closed", failure ?: IllegalStateException(reason))
            status(labels.format("panel.writeFailed", labels["panel.saveVerb"], reason))
            return
        }
        restoreIfStill(saving, before)
        discardFile(target, tab)
    }

    /**
     * Deletes the scratch file [tab] borrowed, now that nothing on screen needs it (ADR-0033).
     *
     * One fixed path is what keeps an untitled document's session warm (ADR-0032), and it is
     * the only thing a run leaves on disk. Deleting it while a run is in flight would pull the
     * source out from under a compiler still reading it, so a busy panel leaves the file alone
     * — the next run overwrites that same path anyway.
     */
    fun discard(tab: EditorTab) {
        val path = tab.scratchPath ?: return
        discardFile(path, tab)
    }

    /**
     * The window is going away: queue every live tab's scratch path, clear the binding and
     * try to delete now (deferred until a busy run ends, ADR-0063).
     */
    fun releaseAll() {
        liveTabs().forEach { tab ->
            tab.scratchPath?.let { discards += it }
            tab.scratchPath = null
        }
        drain()
    }

    /**
     * Retries deferred scratch discards once nothing can be reading them. A path still
     * pointed at by a live tab stays queued until that last holder closes (ADR-0063).
     */
    fun drain() {
        if (discards.isEmpty() || isBusy() || pending > 0) return
        val iterator = discards.iterator()
        while (iterator.hasNext()) {
            val path = iterator.next()
            if (heldBy(path)) continue
            iterator.remove()
            discardNow(path)
        }
    }

    /**
     * Deletes a shared scratch path only when nothing can still be reading it: no run in
     * flight, no scratch write queued, and no other tab pointing at the same path. A path
     * that cannot be deleted yet is remembered and retried when the panel becomes idle
     * (ADR-0063), so a run that ends after its tab closed does not leave residue behind.
     */
    private fun discardFile(path: File, owner: EditorTab) {
        if (isBusy() || pending > 0 || heldBy(path, owner)) {
            discards += path
            return
        }
        discards -= path
        discardNow(path)
    }

    /** Whether a live tab other than [owner] still points at the shared scratch [path]. */
    private fun heldBy(path: File, owner: EditorTab? = null): Boolean =
        liveTabs().any { it !== owner && it.scratchPath == path }

    private fun discardNow(path: File) {
        documentIo.submit({ Scratch.discard(path) }) { outcome ->
            outcome.onFailure { AppLog.report("scratch cleanup failed", it) }
        }
    }

    /** Leaves a status line set by another action alone; only an abandoned "saving" is undone. */
    private fun restoreIfStill(opening: String, before: String) {
        if (statusNow() == opening) status(before)
    }
}
