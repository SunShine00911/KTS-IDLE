package ktsidle.app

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
    private val document: StyledDocument,
    private val attributes: (ConsoleLineStyle) -> AttributeSet,
    private val onChanged: () -> Unit = {}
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

    private val regions = mutableListOf<Region>()
    private var open: Region? = null

    /** Global switch from the context menu; individual hints expand one region at a time. */
    var folding = true
        private set

    /** True when some region is currently showing a hint instead of its middle. */
    val hasFoldedWork: Boolean get() = regions.any { it.buffer.folded }

    /**
     * Writes one chunk of streamed output.
     *
     * The core sends at most 8 KB per chunk, so writing the whole chunk here cannot be the
     * single insert that freezes the window.
     */
    fun append(text: String, style: ConsoleLineStyle) {
        val region = open ?: Region(ConsoleBuffer()).also {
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
        if (start < text.length) region.pending.append(text, start, text.length)
        sync(region)
    }

    /** Ends the current region: text that is not output has arrived, or the console moved on. */
    fun close() {
        val region = open ?: return
        if (region.pending.isNotEmpty()) {
            region.buffer.add(ConsoleLine(region.pending.toString(), region.pendingStyle))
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
        val shown = if (folding) region.buffer.visible() else region.buffer.visible().let {
            region.buffer.expand()
            region.buffer.visible()
        }
        val previous = region.rendered

        // The unfinished line sits after the rendered ones; take it out before comparing.
        if (region.pendingShown.isNotEmpty()) {
            document.remove(region.start + region.renderedLength, region.pendingShown.length)
            region.pendingShown = ""
        }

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
        if (removeCount > 0) document.remove(removeFrom, removeCount)
        var at = removeFrom
        shown.subList(prefix, shown.size - suffix).forEach { line ->
            document.insertString(at, line.text, attributes(line.style))
            at += line.text.length
        }
        region.rendered = shown

        val pendingNow = region.pending.toString()
        if (pendingNow.isNotEmpty()) {
            document.insertString(region.start + region.renderedLength, pendingNow, attributes(region.pendingStyle))
            region.pendingShown = pendingNow
        }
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
        var cursor = 0
        regions.forEach { region ->
            val end = (region.start + region.length).coerceAtMost(shown.length)
            if (region.start > cursor) builder.append(shown, cursor, region.start.coerceAtMost(shown.length))
            val slice = shown.substring(region.start.coerceAtMost(shown.length), end)
            if (region.buffer.folded) {
                // The document holds head + hint + tail; the middle goes back where the hint is.
                val head = region.rendered.take(region.buffer.headLineCount).sumOf { it.text.length }
                val hint = region.rendered.getOrNull(region.buffer.headLineCount)?.text?.length ?: 0
                builder.append(slice, 0, head.coerceAtMost(slice.length))
                builder.append(region.buffer.hiddenText())
                builder.append(slice, (head + hint).coerceAtMost(slice.length), slice.length)
            } else {
                builder.append(slice)
            }
            cursor = end
        }
        if (cursor < shown.length) builder.append(shown, cursor, shown.length)
        return builder.toString()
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
        val head = region.rendered.take(region.buffer.headLineCount).sumOf { it.text.length }
        val hintLength = region.rendered.getOrNull(region.buffer.headLineCount)?.text?.length ?: return false
        val onHint = offset >= region.start + head && offset < region.start + head + hintLength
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
        regions.removeAll { it.start + it.length <= cut }
        regions.forEach { region -> region.start = (region.start - cut).coerceAtLeast(0) }
        if (open != null && open !in regions) open = null
    }
}
