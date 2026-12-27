package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import ktsidle.app.ui.Palette
import ktsidle.app.ui.TextBold
import ktsidle.app.ui.TextFace
import ktsidle.app.ui.TextSize
import ktsidle.core.Log
import ktsidle.core.ScriptDiagnostic
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Cursor
import java.awt.Font
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.InputEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument

/**
 * The console pane: a read-only text stream fed by [ConsoleSink], with the REPL input
 * attached at the bottom (ADR-0019). Colours distinguish output, errors, the echo of
 * what the user typed, and status notices.
 *
 * Diagnostics are drawn as a headline plus indented frames; the `file:line` fragment of a
 * user frame carries a [JumpTarget] and clicking it asks the window to reveal that line
 * (ticket 04). The link is an attribute on the text, not a hyperlink component: making the
 * whole line clickable would turn the console into a field of invisible buttons.
 */
class ConsoleView(
    private val textSize: TextSize = TextSize(),
    private val textFace: TextFace = TextFace(),
    private val labels: AppText = UiText.current,
    private val textBold: TextBold = TextBold()
) : JPanel(BorderLayout()), StructuredConsoleSink {

    /**
     * Called when the user clicks an echoed `>>>` line; the text is loaded back into the
     * shell input but never executed (ticket 03).
     */
    var onInputLineClicked: ((String) -> Unit)? = null

    /** Called when the user clicks a `file:line` fragment of a stack frame (ticket 04). */
    var onJumpRequested: ((JumpTarget) -> Unit)? = null

    /**
     * Asks the window to save the console's own text (ticket v4-04). The file dialog and the
     * status line belong to the panel; this pane only knows what the text is.
     */
    var onSaveRequested: (() -> Unit)? = null

    /**
     * The one place a console copy reaches the system clipboard (ADR-0068). Writing it is not
     * guaranteed: another program can hold the clipboard open, and a headless runtime has no
     * clipboard at all. Tests replace this seam to exercise the failure path.
     */
    internal var clipboardWriter: (String) -> Unit = { text ->
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }

    /**
     * Where a failed copy is reported. The default keeps a `--console` run readable; the
     * panel replaces it to also say so in the window.
     */
    internal var onCopyFailed: (Throwable) -> Unit = { failure ->
        Log.write("[console] clipboard write failed: ${failure.javaClass.name}: ${failure.message}")
    }

    private val textPane = JTextPane().apply {
        isEditable = false
        font = Font(textFace.family, bodyWeight(), textSize.secondary)
        background = Palette.SURFACE
        border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
        // ADR-0056: read through AccessibleText; named so tests and screen readers can tell
        // the output apart from the editor and the REPL input.
        accessibleContext.accessibleName = labels["console.outputName"]
    }

    private val styles = ConsoleStyles()

    /**
     * 命中标记、选中、光标与焦点归属（ADR-0047）。拆出去是因为「怎么标命中」与「怎么追加
     * 输出」不是同一件事，而这一类的函数预算已经到顶。
     */
    internal val find = ConsoleFind(textPane)

    private val scrollPane = JScrollPane(textPane)

    /**
     * The output regions, their fold state, and the document offsets they occupy
     * (ADR-0046 §6). The surgery lives in [FoldedRegions]; this class decides what a click
     * and the menu mean.
     */
    private val folded = FoldedRegions(textPane.styledDocument, styles::forLine, {
        // Folding rewrites the document under the highlights; stale marks would paint the
        // wrong characters yellow until the next search.
        find.clear()
        scrollToBottom()
    }, labels)

    /**
     * Which verbs a console offers is a policy of its own (ticket v4-04), so the menu lives
     * in [ConsoleMenu]; this class keeps the document, the fold state and the streams.
     */
    private val menu = ConsoleMenu(
        pane = textPane,
        folded = folded,
        copyToClipboard = { text -> writeClipboard(text) },
        onJump = { target -> onJumpRequested?.invoke(target) },
        onSave = { onSaveRequested?.invoke() },
        strings = labels
    )

    /** One queued append, and how much of it has been written. */
    private class PendingAppend(
        val text: String,
        val style: SimpleAttributeSet,
        /** Characters already consumed; for a diagnostic, segments already written. */
        val from: Int,
        /** Null for text that is written as it came; otherwise the stream it belongs to. */
        val stream: ConsoleLineStyle? = null,
        /** Set for a rendered diagnostic line, which brings its own segments and links. */
        val diagnostic: DiagnosticLine? = null
    )

    /**
     * Appends waiting for the event thread, in arrival order. A large stdout arrives as one
     * string but is written in [CHUNK_CHARS] pieces, one per event-loop turn; queueing keeps
     * an error printed meanwhile from jumping ahead of the stdout it followed (ADR-0042).
     */
    private val pendingAppends = ArrayDeque<PendingAppend>()
    private var draining = false

    init {
        add(
            JLabel(labels["console.title"]).apply {
                font = font.deriveFont(Font.PLAIN, 12f)
                foreground = Palette.MUTED
                border = BorderFactory.createEmptyBorder(4, 8, 4, 0)
            },
            BorderLayout.NORTH
        )
        add(scrollPane, BorderLayout.CENTER)

        // The console zooms with everything else, and its own wheel zooms too: an editor that
        // grows while the output it produced stays at 13 pt is the split this fixes (ADR-0043).
        textSize.onChange { applyTextSize() }
        textFace.onChange { applyTextSize() }
        // ADR-0073: the output follows the window's bold switch like the editor does.
        textBold.onChange { applyTextSize() }
        textPane.addMouseWheelListener { event ->
            if (!event.isControlDown) return@addMouseWheelListener
            event.consume()
            textSize.adjust(if (event.wheelRotation < 0) 1 else -1)
        }

        textPane.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                // The keyboard follows the click: Ctrl+F / F3 decide what to search by asking
                // which text has focus, and a click that left focus behind would answer "editor"
                // for a console the user is looking at (ticket v5-04).
                textPane.requestFocusInWindow()
                val offset = textPane.viewToModel2D(e.point)
                if (folded.toggleAt(offset)) return
                clickAt(offset)
            }

            override fun mousePressed(e: MouseEvent) = if (e.isPopupTrigger) menu.show(e) else Unit

            override fun mouseReleased(e: MouseEvent) = if (e.isPopupTrigger) menu.show(e) else Unit
        })

        // A hand cursor is the only cue that a fragment is clickable; without it the
        // underline alone looks like emphasis.
        textPane.addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) {
                val overLink = jumpTargetAt(textPane.viewToModel2D(e.point)) != null
                textPane.cursor = Cursor.getPredefinedCursor(
                    if (overLink) Cursor.HAND_CURSOR else Cursor.TEXT_CURSOR
                )
            }
        })
    }

    override fun appendOutput(text: String) = append(text, styles.output, ConsoleLineStyle.Output)

    override fun appendError(text: String) = append(text, styles.error, ConsoleLineStyle.Error)

    override fun appendDiagnostic(text: String) = append(text, styles.diagnostic)

    override fun appendDiagnostic(diagnostic: ScriptDiagnostic) {
        val lines = DiagnosticText.render(diagnostic, labels)
        runOnEdt { lines.forEach { line -> enqueue(PendingAppend("", styles.diagnostic, 0, diagnostic = line)) } }
    }

    override fun appendInput(text: String) = append(text, styles.input)

    override fun appendNotice(text: String) = append(text, styles.notice)

    /** Puts the REPL input line at the foot of the console. */
    fun attachInput(input: Component) {
        add(input, BorderLayout.SOUTH)
        // Growing the shell shrinks the viewport; keep the newest output in sight rather
        // than letting the scroll position drift upwards (ticket 03).
        input.addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                revalidate()
                SwingUtilities.invokeLater { scrollToBottom() }
            }
        })
    }

    /** Pins the view to the last line. */
    fun scrollToBottom() {
        textPane.caretPosition = textPane.document.length
    }

    /**
     * Text of the echoed `>>>` line containing [offset], or null when that line is output,
     * a diagnostic, a notice or part of a multi-line continuation. Pure document math: no
     * layout is needed, so it behaves the same headless as on screen.
     */
    internal fun inputLineAt(offset: Int): String? {
        val document = textPane.document
        if (offset < 0 || offset > document.length) return null
        val text = document.getText(0, document.length)
        val start = text.lastIndexOf('\n', offset - 1) + 1
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        val line = text.substring(start, end.coerceAtLeast(start))
        return line.takeIf { it.startsWith(INPUT_PREFIX) }?.removePrefix(INPUT_PREFIX)
    }

    /**
     * Jump target of the `file:line` fragment containing [offset], or null when that
     * fragment is output, a frame without a location, or plain text.
     */
    internal fun jumpTargetAt(offset: Int): JumpTarget? {
        val document = textPane.styledDocument
        if (offset < 0 || offset >= document.length) return null
        return document.getCharacterElement(offset).attributes.getAttribute(ConsoleStyles.JUMP) as? JumpTarget
    }

    /** Test seam for the click handler: same path a real mouse click takes. */
    internal fun clickAt(offset: Int) {
        jumpTargetAt(offset)?.let { target ->
            onJumpRequested?.invoke(target)
            return
        }
        val listener = onInputLineClicked ?: return
        inputLineAt(offset)?.let(listener)
    }

    // ---- context menu (ADR-0046 §6, ticket v4-04) ----------------------------

    /** Test seam: the menu itself, so "which verbs" can be asserted without a Robot. */
    internal fun menu(): ConsoleMenu = menu

    /** Test seam: selects a range the way dragging over the output would. */
    internal fun selectRange(from: Int, to: Int) = textPane.select(from, to)

    /** Test seam: the caret offset, to prove streaming does not move a reader's selection. */
    internal fun caretPosition(): Int = textPane.caretPosition

    /**
     * Test seam: the current selection as a match range (inclusive end), or null when the
     * caret is collapsed — the same convention as [ConsoleFind.selectionRange].
     */
    internal fun selectionRange(): IntRange? {
        val start = textPane.selectionStart
        val end = textPane.selectionEnd
        return if (start >= end) null else start..(end - 1)
    }

    /** Test seam: swap in a document that fails an insert, to observe a requeued chunk (ADR-0073). */
    internal fun replaceDocumentForTest(document: StyledDocument) {
        textPane.document = document
        folded.replaceDocument(document)
    }

    /** Test seam: the switch the user would click, so the menu item's state moves too. */
    internal fun setFoldingForTest(enabled: Boolean) = menu.setFoldingForTest(enabled)

    /** Test seam: expand the fold whose hint contains [offset], exactly as a click would. */
    internal fun toggleFoldAt(offset: Int): Boolean = folded.toggleAt(offset)

    override fun clear() = runOnEdt {
        // A queued chunk would otherwise repaint the console the user just cleared.
        pendingAppends.clear()
        draining = false
        textPane.document.remove(0, textPane.document.length)
        folded.clear()
        find.clear()
    }

    /**
     * Keeps the newest [keep] run blocks and removes everything before the oldest survivor
     * (ticket 06). Cutting by block boundary — never by character count — is what keeps a
     * stack trace from being sliced in half.
     *
     * Check blocks count here too (ticket 13): they are blocks, and one that trimming did
     * not recognise would never be removed from a long session.
     */
    override fun trimRuns(keep: Int) {
        runOnEdt {
            val document = textPane.styledDocument
            val text = document.getText(0, document.length)
            val starts = RunBlocks.blockStart(labels).findAll(text)
                .map { it.range.first }
                .toList()
            if (starts.size <= keep) return@runOnEdt
            // Never slice through a folded region: half a region would keep offsets and
            // rendered lengths that no longer match the document (ADR-0061).
            val cut = folded.safeCut(starts[starts.size - keep])
            if (cut <= 0) return@runOnEdt
            document.remove(0, cut)
            // Folded regions move with their text; the ones that were cut are gone with it.
            folded.cutPrefix(cut)
        }
    }

    /** Snapshot of what is on screen: the console's own text, hints included. */
    fun text(): String = textPane.document.getText(0, textPane.document.length)

    /** Everything, with each folded middle spliced back in — what copy and save hand over. */
    fun fullText(): String = folded.fullText(text())

    /**
     * Appends one chunk, in order with everything else queued.
     *
     * [stream] marks text that belongs to a run's output: it is written line by line so it can
     * be folded while the run is still printing (ADR-0046 §6). Notices, echoes and diagnostics
     * keep the plain path and also close the current output region.
     */
    private fun append(text: String, style: SimpleAttributeSet, stream: ConsoleLineStyle? = null) {
        if (text.isEmpty()) return
        runOnEdt { enqueue(PendingAppend(text, style, 0, stream)) }
    }

    /** Queues [item] on the event thread and starts draining if nothing else is. */
    private fun enqueue(item: PendingAppend) {
        pendingAppends.addLast(item)
        if (!draining) {
            draining = true
            appendNextChunk()
        }
    }

    /**
     * Writes the next [CHUNK_CHARS] of the oldest queued append.
     *
     * A single `insertString` of a whole run's output makes the event thread lay out the
     * entire document before it can paint again: a 16 MB stdout froze the window for
     * seconds, which reads exactly like the process being killed. Chunking leaves the queue
     * between pieces, so repaint, scroll and Stop all stay responsive.
     */
    private fun appendNextChunk() {
        // Iterative on purpose: a paused EDT lets thousands of short appends queue behind one
        // chunked output, and draining them by recursion overflowed the event-thread stack
        // while leaving `draining` stuck at true (ADR-0066).
        var scheduled = false
        try {
            while (true) {
                val head = pendingAppends.removeFirstOrNull()
                if (head == null) {
                    draining = false
                    return
                }
                if (!writeQueued(head)) continue
                // One piece per turn: this is the yield that lets the window repaint, scroll and
                // notice Stop while a huge run is still being written.
                SwingUtilities.invokeLater { appendNextChunk() }
                scheduled = true
                return
            }
        } finally {
            // An exception must not leave the drain gate closed: the remaining queue waits for
            // the next enqueue to pick it up instead of stranding every future append.
            if (!scheduled) draining = false
        }
    }

    /**
     * Writes one chunk of [head]; returns true when text remains for a later turn.
     *
     * A failed write puts the item back at the front of [pendingAppends] from its unconsumed
     * offset and rethrows (ADR-0073): the caller's `finally` reopens the gate, and the next
     * enqueue retries the remainder in order instead of losing it until something else prints.
     * Nothing is retried here — an event thread that keeps failing would loop forever.
     */
    private fun writeQueued(head: PendingAppend): Boolean {
        val diagnostic = head.diagnostic
        if (diagnostic != null) {
            writeDiagnostic(head, diagnostic)
            return false
        }
        val follow = followingTail(textPane)
        val end = chunkEnd(head.text, head.from)
        val piece = head.text.substring(head.from, end)
        try {
            writePiece(head, piece)
        } catch (failure: Throwable) {
            // A stream piece is already absorbed into the fold model before its document sync
            // can fail, so it is consumed: resume after it and let the next sync write it once.
            // A plain piece never reached the document, so all of it is still owed.
            requeue(head, if (head.stream != null) end else head.from)
            throw failure
        }
        restoreTail(textPane, follow)
        if (end >= head.text.length) return false
        pendingAppends.addFirst(PendingAppend(head.text, head.style, end, head.stream))
        return true
    }

    /** Puts the unconsumed remainder of [head] back at the front of the queue, if any. */
    private fun requeue(head: PendingAppend, from: Int) {
        if (from >= head.text.length) return
        pendingAppends.addFirst(PendingAppend(head.text, head.style, from, head.stream))
    }

    /**
     * Writes one rendered diagnostic line, segment by segment.
     *
     * A segment insert can fail after earlier segments landed (ADR-0073), so the requeued
     * item remembers how many segments are already on screen and resumes from there.
     */
    private fun writeDiagnostic(head: PendingAppend, diagnostic: DiagnosticLine) {
        val follow = followingTail(textPane)
        var next = head.from
        try {
            folded.close()
            val document: StyledDocument = textPane.styledDocument
            while (next < diagnostic.segments.size) {
                val segment = diagnostic.segments[next]
                document.insertString(document.length, segment.text, styles.forSegment(diagnostic, segment))
                next++
            }
            document.insertString(document.length, "\n", styles.base(diagnostic))
            restoreTail(textPane, follow)
        } catch (failure: Throwable) {
            pendingAppends.addFirst(PendingAppend("", head.style, next, diagnostic = diagnostic))
            throw failure
        }
    }

    /** Writes [piece] through the stream fold or as a plain insert, per [head]'s kind. */
    private fun writePiece(head: PendingAppend, piece: String) {
        if (head.stream != null) {
            // Stream pieces are chunked like plain text: one huge chunk would freeze the EDT
            // in the same way, and pending text that never gets a newline is the worst case
            // for both the layout and the old remove-and-reinsert sync (ADR-0061).
            folded.append(piece, head.stream)
        } else {
            folded.close()
            val document: StyledDocument = textPane.styledDocument
            document.insertString(document.length, piece, head.style)
        }
    }

    /** Point size the console is drawn at; the test seam for "did the console follow". */
    internal fun fontSize(): Int = textPane.font.size

    /** The family actually on the output, so a test can see what the window is drawn in. */
    internal fun fontFamily(): String = textPane.font.family

    /**
     * Test seam: the size the first run is *drawn* at. Text already on screen follows the
     * component font because the run carries no size of its own, and that is worth pinning:
     * a refactor that stamps an explicit size into the runs would leave old output behind
     * while new output arrived at the new size.
     */
    internal fun firstRunSize(): Int =
        StyleConstants.getFontSize(textPane.styledDocument.getCharacterElement(0).attributes)

    /**
     * Delivers a wheel event as the platform would, so the Ctrl check in the listener is
     * exercised rather than re-implemented by the test.
     */
    internal fun dispatchWheel(rotation: Int, control: Boolean) {
        val modifiers = if (control) InputEvent.CTRL_DOWN_MASK else 0
        textPane.dispatchEvent(
            MouseWheelEvent(
                textPane,
                MouseEvent.MOUSE_WHEEL,
                System.currentTimeMillis(),
                modifiers,
                0,
                0,
                0,
                false,
                MouseWheelEvent.WHEEL_UNIT_SCROLL,
                1,
                rotation
            )
        )
    }

    private fun applyTextSize() {
        textPane.font = Font(textFace.family, bodyWeight(), textSize.secondary)
        textPane.revalidate()
        textPane.repaint()
    }

    /** ADR-0073: the output text takes the shared weight. */
    private fun bodyWeight(): Int = if (textBold.enabled) Font.BOLD else Font.PLAIN

    /** Test seam: whether the output text is actually drawn bold. */
    internal fun fontBold(): Boolean = textPane.font.isBold

    private companion object {
        /** Echo prefix for a submitted shell line; continuation lines use `...` and are skipped. */
        const val INPUT_PREFIX = ">>> "
    }
}

/**
 * True when the caret is at the end with nothing selected — the state in which new output
 * should keep the view pinned to the last line (ADR-0061). A reader who selected text or
 * moved the caret up to read must not have that selection yanked away by the next chunk.
 */
private fun followingTail(pane: JTextPane): Boolean =
    pane.selectionStart == pane.selectionEnd && pane.caretPosition >= pane.document.length

private fun restoreTail(pane: JTextPane, follow: Boolean) {
    if (follow) pane.caretPosition = pane.document.length
}

/**
 * Chars per event-loop turn. Large enough that ordinary output is still one insert,
 * small enough that the EDT gets a chance to paint between the pieces of a huge one.
 */
private const val CHUNK_CHARS = 32 * 1024

/** End index of the piece written this turn; never splits a surrogate pair. */
private fun chunkEnd(text: String, from: Int): Int {
    var end = minOf(text.length, from + CHUNK_CHARS)
    if (end < text.length && end - 1 > from && Character.isHighSurrogate(text[end - 1])) end--
    return end
}

/** A copy that the clipboard refuses is reported, never thrown into the event thread (ADR-0068). */
private fun ConsoleView.writeClipboard(text: String) {
    try {
        clipboardWriter(text)
    } catch (failure: Exception) {
        onCopyFailed(failure)
    }
}

