package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import javax.swing.text.AttributeSet
import javax.swing.text.StyledDocument

/**
 * Keeps the document in line with a stream of output lines, folding long regions as it goes
 * (ADR-0046 §6).
 *
 * Separate from [ConsoleView] because it is document surgery, not widget assembly: it owns
 * the offsets, the diff and the fold state, and knows nothing about colours beyond the
 * mapper it is given. The view still decides what a click on the hint means in terms of
 * focus and scrolling.
 */
internal class FoldedRegions(
    private var document: StyledDocument,
    private val attributes: (ConsoleLineStyle) -> AttributeSet,
    private val onChanged: () -> Unit = {},
    private val labels: AppText = UiText.current
) {

    /** One contiguous run of output, and the document range it currently occupies. */
    private class Region(val buffer: ConsoleBuffer) {
        var start = 0
        var rendered: List<ConsoleLine> = emptyList()

        /** The unfinished line at the end of the region — a prompt may have no newline yet. */
        val pending = StringBuilder()
        var pendingStyle = ConsoleLineStyle.Output
        var pendingShown = ""

        val renderedLength: Int get() = rendered.sumOf { it.text.length }
        val length: Int get() = renderedLength + pendingShown.length
    }

    /** Rendered width of the head lines kept above a fold hint. */
    private fun headLength(region: Region): Int =
        region.rendered.take(region.buffer.headLineCount).sumOf { it.text.length }

    /** Rendered width of the fold hint line, or null when the region has no hint rendered. */
    private fun hintLength(region: Region): Int? =
        region.rendered.getOrNull(region.buffer.headLineCount)?.text?.length

    private val regions = mutableListOf<Region>()
    private var open: Region? = null

    /** Global switch from the context menu; individual hints expand one region at a time. */
    var folding = true
        private set

    /**
     * Test seam (ADR-0073): the console swapped its document for one that fails on demand,
     * so folding has to write there too. The old regions belonged to the old document.
     */
    internal fun replaceDocument(replacement: StyledDocument) {
        regions.clear()
        open = null
        document = replacement
    }

    /** True when some region is currently showing a hint instead of its middle. */
    val hasFoldedWork: Boolean get() = regions.any { it.buffer.folded }

    /**
     * Writes one chunk of streamed output.
     *
     * The core sends at most 8 KB per chunk, so writing the whole chunk here cannot be the
     * single insert that freezes the window.
     */
    fun append(text: String, style: ConsoleLineStyle) {
        val region = open ?: Region(ConsoleBuffer(labels = labels)).also {
            it.start = document.length
            regions += it
            open = it
        }
        var start = 0
        while (true) {
            val newline = text.indexOf('\n', start)
            if (newline < 0) break
            region.pending.append(text, start, newline + 1)
            region.buffer.add(ConsoleLine(region.pending.toString(), style))
            region.pending.setLength(0)
            region.pendingStyle = style
            start = newline + 1
        }
        if (start < text.length) {
            region.pending.append(text, start, text.length)
            region.pendingStyle = style
        }
        sync(region)
    }

    /** Ends the current region: text that is not output has arrived, or the console moved on. */
    fun close() {
        val region = open ?: return
        if (region.pending.isNotEmpty()) {
            // Output that never ended with a newline still has to end its line in the console:
            // otherwise the next diagnostic or page footer is glued onto the same row (ADR-0061).
            val text = region.pending.toString().let { if (it.endsWith("\n")) it else "$it\n" }
            region.buffer.add(ConsoleLine(text, region.pendingStyle))
            region.pending.setLength(0)
        }
        sync(region)
        region.pendingShown = ""
        open = null
    }

    /**
     * Brings the document in line with the model, touching only what changed.
     *
     * Rewriting the whole region per line would make a hundred thousand lines into a hundred
     * thousand full re-inserts; the folded view is at most [ConsoleBuffer.FOLD_AFTER] lines,
     * so a prefix/suffix diff leaves one removal and a handful of inserts.
     */
    private fun sync(region: Region) {
        if (!folding) region.buffer.expand()
        val shown = region.buffer.visible()
        val previous = region.rendered

        // The unfinished line is no longer taken out and re-inserted as a whole: an output line
        // without newlines arrives in many chunks, and rewriting the growing pending text on
        // every chunk was quadratic in its length (ADR-0061). The diff below only touches the
        // rendered lines; the pending text then grows in place, or is replaced if it reset.
        var prefix = 0
        while (prefix < previous.size && prefix < shown.size && previous[prefix] == shown[prefix]) prefix++
        var suffix = 0
        while (suffix < previous.size - prefix && suffix < shown.size - prefix &&
            previous[previous.size - 1 - suffix] == shown[shown.size - 1 - suffix]
        ) {
            suffix++
        }

        val removeFrom = region.start + previous.subList(0, prefix).sumOf { it.text.length }
        val removeCount = previous.subList(prefix, previous.size - suffix).sumOf { it.text.length }
        if (removeCount > 0) {
            document.remove(removeFrom, removeCount)
            // ADR-0073: state follows every successful document edit. If a later insert
            // throws, the next sync sees exactly what is on screen and resumes from there
            // instead of replaying the lines already written.
            region.rendered = previous.subList(0, prefix) + previous.subList(previous.size - suffix, previous.size)
            shiftFollowing(region, -removeCount)
        }
        var at = removeFrom
        for (lineIndex in prefix until shown.size - suffix) {
            val line = shown[lineIndex]
            document.insertString(at, line.text, attributes(line.style))
            at += line.text.length
            region.rendered = region.rendered.toMutableList().apply { add(lineIndex, line) }
            shiftFollowing(region, line.text.length)
        }

        updatePending(region)
    }

    /**
     * Brings the document's pending tail in line with the model. The pending text sits right
     * after the rendered lines and has just been shifted there by the rendered diff.
     */
    private fun updatePending(region: Region) {
        val pendingNow = region.pending.toString()
        val old = region.pendingShown
        if (pendingNow == old) return
        val base = region.start + region.renderedLength
        if (pendingNow.startsWith(old)) {
            val added = pendingNow.substring(old.length)
            if (added.isNotEmpty()) {
                document.insertString(base + old.length, added, attributes(region.pendingStyle))
                region.pendingShown = pendingNow
                shiftFollowing(region, added.length)
            }
        } else {
            if (old.isNotEmpty()) {
                document.remove(base, old.length)
                region.pendingShown = ""
                shiftFollowing(region, -old.length)
            }
            if (pendingNow.isNotEmpty()) {
                document.insertString(base, pendingNow, attributes(region.pendingStyle))
                region.pendingShown = pendingNow
                shiftFollowing(region, pendingNow.length)
            }
        }
    }

    private fun shiftFollowing(region: Region, delta: Int) {
        if (delta == 0) return
        val index = regions.indexOf(region)
        if (index < 0) return
        for (next in index + 1 until regions.size) regions[next].start += delta
    }

    /**
     * Everything, with each folded middle spliced back in — what copy and save hand over.
     *
     * [shown] is the document's own text: the regions know where they are, so the hidden
     * lines go back exactly where the hint stands.
     */
    fun fullText(shown: String): String {
        if (!hasFoldedWork) return shown
        val builder = StringBuilder(shown.length)
        walk(shown, { from, to -> builder.append(shown, from, to) }, { hidden -> builder.append(hidden) })
        return builder.toString()
    }

    /**
     * The part of the full text that corresponds to the shown range `[from, to)` — the copy
     * verb for a selection (ticket v4-04). A selection that runs across a fold hint gets the
     * hidden lines, not the hint: the user asked for what the script printed.
     */
    fun textIn(shown: String, from: Int, to: Int): String {
        val lo = from.coerceIn(0, shown.length)
        val hi = to.coerceIn(lo, shown.length)
        if (!hasFoldedWork) return shown.substring(lo, hi)
        val full = fullText(shown)
        val start = fullOffset(shown, lo).coerceAtMost(full.length)
        val end = fullOffset(shown, hi).coerceAtMost(full.length).coerceAtLeast(start)
        return full.substring(start, end)
    }

    /**
     * Where [offset] of the shown text lands in the full text: each folded middle inserts its
     * lines where its hint stands.
     *
     * A selection edge *inside* the hint has no exact answer — one hint line stands for many
     * — so it is interpolated across the hidden range instead of snapping to either end.
     */
    private fun fullOffset(shown: String, offset: Int): Int {
        var shift = 0
        regions.forEach { region ->
            val start = region.start.coerceAtMost(shown.length)
            if (offset <= start) return offset + shift
            val end = (region.start + region.length).coerceAtMost(shown.length)
            if (!region.buffer.folded) return@forEach
            if (offset >= end) {
                shift += region.buffer.hiddenText().length
                return@forEach
            }
            val hintStart = start + headLength(region)
            val hint = hintLength(region) ?: 0
            val hintEnd = hintStart + hint
            val hidden = region.buffer.hiddenText()
            return when {
                offset <= hintStart -> offset + shift
                offset >= hintEnd -> offset + shift + hidden.length
                else -> {
                    val within = offset - hintStart
                    hintStart + shift + (hidden.length.toLong() * within / hint).toInt()
                }
            }
        }
        return offset + shift
    }

    /**
     * One walker for both copy verbs and for full text: two implementations of "where does
     * the middle go" would disagree the first time either changed.
     */
    private inline fun walk(
        shown: String,
        text: (Int, Int) -> Unit,
        hidden: (String) -> Unit
    ) {
        var cursor = 0
        regions.forEach { region ->
            val start = region.start.coerceAtMost(shown.length)
            val end = (region.start + region.length).coerceAtMost(shown.length)
            if (start > cursor) text(cursor, start)
            if (region.buffer.folded) {
                // The document holds head + hint + tail; the middle goes back where the hint is.
                val head = headLength(region)
                val hint = hintLength(region) ?: 0
                val headEnd = (start + head).coerceAtMost(end)
                if (start < headEnd) text(start, headEnd)
                hidden(region.buffer.hiddenText())
                val tailStart = (start + head + hint).coerceAtMost(end)
                if (tailStart < end) text(tailStart, end)
            } else if (start < end) {
                text(start, end)
            }
            cursor = maxOf(cursor, end)
        }
        if (cursor < shown.length) text(cursor, shown.length)
    }

    /**
     * Collapses runs of blank lines in every region (IDLE `Squeeze`, ticket v4-04).
     *
     * Unlike folding this **edits the model**: the squeezed lines are gone from copy and from
     * save as well, which is what the action says it does. ADR-0046 §6 protects folding's
     * reversibility, not this — a user who asks to squeeze is asking to drop the blanks.
     */
    fun squeezeAll(): Boolean {
        var changed = false
        regions.forEach { region ->
            if (region.buffer.squeeze()) {
                sync(region)
                changed = true
            }
        }
        if (changed) onChanged()
        return changed
    }

    /**
     * Expands the folded region whose hint contains [offset].
     *
     * @return true when the click was on a hint and the region is now open. False means the
     * offset belongs to something else, so the caller keeps looking for a handler.
     */
    fun toggleAt(offset: Int): Boolean {
        val region = regions.firstOrNull {
            it.buffer.folded && offset >= it.start && offset < it.start + it.renderedLength
        } ?: return false
        val hint = hintLength(region) ?: return false
        val onHint = offset >= region.start + headLength(region) && offset < region.start + headLength(region) + hint
        if (!onHint || !region.buffer.expand()) return false
        sync(region)
        onChanged()
        return true
    }

    /**
     * Turns folding on or off for the whole console, not one region: a reader who wants a
     * long output folded once wants it folded everywhere.
     */
    fun setFolding(enabled: Boolean) {
        folding = enabled
        regions.forEach { region ->
            if (enabled) region.buffer.collapse() else region.buffer.expand()
            sync(region)
        }
        onChanged()
    }

    fun clear() {
        regions.clear()
        open = null
    }

    /** The document lost its first [cut] characters; folded regions move with their text. */
    fun cutPrefix(cut: Int) {
        // A region that started before the cut cannot be tracked any more: its offsets and
        // rendered lengths described text that is no longer there. Dropping it (rather than
        // clamping `start` to 0 with the old length) prevents a later sync from splicing at
        // offsets outside the document (ADR-0061). Callers avoid partial cuts with [safeCut].
        regions.removeAll { it.start < cut }
        regions.forEach { region -> region.start -= cut }
        if (open != null && open !in regions) open = null
    }

    /**
     * Largest offset not greater than [cut] that does not fall inside a remembered region.
     * Cutting through a region would leave a live region whose text is half gone, so the
     * trimmer asks for a boundary it can actually use.
     */
    fun safeCut(cut: Int): Int {
        if (cut <= 0) return 0
        val inside = regions.firstOrNull { cut > it.start && cut < it.start + it.length } ?: return cut
        return inside.start
    }
}
