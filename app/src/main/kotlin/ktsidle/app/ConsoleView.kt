package ktsidle.app

import java.awt.BorderLayout
import java.awt.Color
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
import javax.swing.JCheckBoxMenuItem
import javax.swing.JLabel
import javax.swing.JMenuItem
import javax.swing.JPanel
import javax.swing.JPopupMenu
import javax.swing.JScrollPane
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.text.AttributeSet
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument
import ktsidle.app.ui.TextSize
import ktsidle.core.ScriptDiagnostic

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
class ConsoleView(private val textSize: TextSize = TextSize()) : JPanel(BorderLayout()), StructuredConsoleSink {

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

    /** Where the last right-click landed, for the menu's 「转到」 item. */
    private var popupOffset = -1

    private val textPane = JTextPane().apply {
        isEditable = false
        font = Font(Font.MONOSPACED, Font.PLAIN, textSize.secondary)
        background = Color(0xFBFBFB)
        border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
    }

    private val styles = ConsoleStyles()

    private val scrollPane = JScrollPane(textPane)

    /**
     * The output regions, their fold state, and the document offsets they occupy
     * (ADR-0046 §6). The surgery lives in [FoldedRegions]; this class decides what a click
     * and the menu mean.
     */
    private val folded = FoldedRegions(textPane.styledDocument, styles::forLine) { scrollToBottom() }

    private val popup = JPopupMenu()

    /** The context-menu switch; its label says what is folded, its state says whether. */
    private val foldItem: JCheckBoxMenuItem = JCheckBoxMenuItem(FOLD_LONG).apply {
        isSelected = true
        addActionListener { setFolding(!folded.folding) }
    }

    /** Copy of the selection only, folded middles spliced back (ticket v4-04). */
    private val copySelectionItem: JMenuItem = menuItem(COPY_SELECTION) { copySelection() }

    /** Jump to the `file:line` the selection or the click points at. */
    private val jumpItem: JMenuItem = menuItem(JUMP_TO) { jumpTargetFromMenu()?.let { onJumpRequested?.invoke(it) } }

    /** One queued append, and how much of it has been written. */
    private class PendingAppend(
        val text: String,
        val style: SimpleAttributeSet,
        val from: Int,
        /** Null for text that is written as it came; otherwise the stream it belongs to. */
        val stream: ConsoleLineStyle? = null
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
            JLabel("控制台").apply {
                font = font.deriveFont(Font.PLAIN, 12f)
                foreground = Color(0x6B6B6B)
                border = BorderFactory.createEmptyBorder(4, 8, 4, 0)
            },
            BorderLayout.NORTH
        )
        add(scrollPane, BorderLayout.CENTER)

        // The console zooms with everything else, and its own wheel zooms too: an editor that
        // grows while the output it produced stays at 13 pt is the split this fixes (ADR-0043).
        textSize.onChange { applyTextSize() }
        textPane.addMouseWheelListener { event ->
            if (!event.isControlDown) return@addMouseWheelListener
            event.consume()
            textSize.adjust(if (event.wheelRotation < 0) 1 else -1)
        }

        textPane.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                val offset = textPane.viewToModel2D(e.point)
                if (folded.toggleAt(offset)) return
                clickAt(offset)
            }

            override fun mousePressed(e: MouseEvent) = maybePopup(e)

            override fun mouseReleased(e: MouseEvent) = maybePopup(e)
        })

        // Three copy verbs, because a console has three answers to "which text": what you
        // selected, what is on screen, and everything the script wrote (ADR-0046 §6). The
        // folded middle must never go missing from the last one.
        popup.add(copySelectionItem)
        popup.add(menuItem(COPY_VISIBLE) { copyToClipboard(text()) })
        popup.add(menuItem(COPY_ALL) { copyToClipboard(fullText()) })
        popup.addSeparator()
        popup.add(jumpItem)
        popup.add(menuItem(SQUEEZE) { squeezeBlankLines() })
        popup.addSeparator()
        popup.add(foldItem)
        popup.add(menuItem(SAVE_AS) { onSaveRequested?.invoke() })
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
        DiagnosticText.render(diagnostic).forEach { line -> append(line) }
    }

    override fun appendInput(text: String) = append(text, styles.input)

    override fun appendNotice(text: String) = append(text, styles.notice)

    /** Puts the REPL input line at the foot of the console. */
    fun attachInput(input: java.awt.Component) {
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

    // ---- context menu (ADR-0046 §6) ------------------------------------------

    private fun menuItem(label: String, body: () -> Unit) = JMenuItem(label).apply {
        addActionListener { body() }
    }

    private fun maybePopup(event: MouseEvent) {
        if (!event.isPopupTrigger) return
        popupOffset = textPane.viewToModel2D(event.point)
        updateMenuState()
        popup.show(textPane, event.x, event.y)
    }

    /**
     * Two verbs only mean something with a selection or a location under the cursor; a greyed
     * item says that up front instead of failing silently when clicked.
     */
    private fun updateMenuState() {
        copySelectionItem.isEnabled = textPane.selectionStart < textPane.selectionEnd
        jumpItem.isEnabled = jumpTargetFromMenu() != null
    }

    private fun copySelection() {
        val text = copiedSelectionText()
        if (text.isNotEmpty()) copyToClipboard(text)
    }

    /** What 「复制选中」 puts on the clipboard: the selection, folded middles spliced back. */
    internal fun copiedSelectionText(): String {
        val from = textPane.selectionStart
        val to = textPane.selectionEnd
        if (from >= to) return ""
        return folded.textIn(text(), from, to)
    }

    /** Test seam: selects a range the way dragging over the output would. */
    internal fun selectRange(from: Int, to: Int) = textPane.select(from, to)

    /**
     * The `file:line` this menu action should follow: the selection first (a user who
     * selected text meant that text), then the line the click landed on.
     */
    private fun jumpTargetFromMenu(): JumpTarget? {
        textPane.selectedText?.takeIf { it.isNotBlank() }?.let { selected ->
            LocationText.find(selected)?.let { return it }
        }
        return LocationText.find(lineTextAt(popupOffset))
    }

    /** The whole line containing [offset], without its newline; empty off the document. */
    private fun lineTextAt(offset: Int): String {
        val document = textPane.document
        if (offset < 0 || offset > document.length) return ""
        val all = document.getText(0, document.length)
        val start = all.lastIndexOf('\n', offset - 1) + 1
        val end = all.indexOf('\n', offset).let { if (it < 0) all.length else it }
        return all.substring(start, end.coerceAtLeast(start))
    }

    private fun squeezeBlankLines() = runOnEdt { folded.squeezeAll() }

    private fun copyToClipboard(text: String) {
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
    }

    /**
     * Turns folding on or off for the whole console, not one region: a reader who wants the
     * long output folded once wants it folded everywhere, and a region expanded by hand keeps
     * its own state until this moves.
     */
    private fun setFolding(enabled: Boolean) = runOnEdt {
        foldItem.isSelected = enabled
        folded.setFolding(enabled)
    }

    /** Test seam: the menu item the user would click. */
    internal fun setFoldingForTest(enabled: Boolean) = setFolding(enabled)

    /** Test seam: the label of the fold switch, so a UI change cannot silently mislabel it. */
    internal fun foldSwitchLabel(): String = foldItem.text

    /** Test seam: the menu as the user sees it, so a missing verb is a red test. */
    internal fun contextMenuLabels(): List<String> =
        (0 until popup.componentCount).mapNotNull { (popup.getComponent(it) as? JMenuItem)?.text }

    /** Test seam: clicks a menu item by label; false when there is no such item. */
    internal fun clickMenuItem(label: String): Boolean {
        val item = (0 until popup.componentCount)
            .mapNotNull { popup.getComponent(it) as? JMenuItem }
            .firstOrNull { it.text == label } ?: return false
        item.doClick()
        return true
    }

    /** Test seam: greys the menu exactly as a right-click at [offset] would. */
    internal fun refreshMenuAt(offset: Int) {
        popupOffset = offset
        updateMenuState()
    }

    /** Test seam: whether the menu item is clickable, so "greys out" is assertable. */
    internal fun menuItemEnabled(label: String): Boolean =
        (0 until popup.componentCount)
            .mapNotNull { popup.getComponent(it) as? JMenuItem }
            .firstOrNull { it.text == label }
            ?.isEnabled ?: false

    /** Test seam: expand the fold whose hint contains [offset], exactly as a click would. */
    internal fun toggleFoldAt(offset: Int): Boolean = folded.toggleAt(offset)

    override fun clear() = runOnEdt {
        // A queued chunk would otherwise repaint the console the user just cleared.
        pendingAppends.clear()
        draining = false
        textPane.document.remove(0, textPane.document.length)
        folded.clear()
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
            val starts = RunBlocks.BLOCK_START.findAll(text)
                .map { it.range.first }
                .toList()
            if (starts.size <= keep) return@runOnEdt
            val cut = starts[starts.size - keep]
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
        runOnEdt {
            pendingAppends.addLast(PendingAppend(text, style, 0, stream))
            if (!draining) {
                draining = true
                appendNextChunk()
            }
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
        val head = pendingAppends.removeFirstOrNull()
        if (head == null) {
            draining = false
            return
        }
        if (head.stream != null) {
            folded.append(head.text.substring(head.from), head.stream)
            textPane.caretPosition = textPane.document.length
            appendNextChunk()
            return
        }
        folded.close()
        val document: StyledDocument = textPane.styledDocument
        var end = minOf(head.text.length, head.from + CHUNK_CHARS)
        // Never split a surrogate pair: half a character renders as a replacement box.
        if (end < head.text.length && end - 1 > head.from && Character.isHighSurrogate(head.text[end - 1])) {
            end--
        }
        document.insertString(document.length, head.text.substring(head.from, end), head.style)
        textPane.caretPosition = document.length
        if (end < head.text.length) {
            pendingAppends.addFirst(PendingAppend(head.text, head.style, end, head.stream))
            // One piece per turn: this is the yield that lets the window repaint, scroll and
            // notice Stop while a huge run is still being written.
            SwingUtilities.invokeLater { appendNextChunk() }
        } else {
            // Nothing left of this one; the next queued append starts now.
            appendNextChunk()
        }
    }

    /** One rendered diagnostic line; every segment may carry its own link. */
    private fun append(line: DiagnosticLine) {
        runOnEdt {
            val document: StyledDocument = textPane.styledDocument
            line.segments.forEach { segment ->
                document.insertString(document.length, segment.text, styles.forSegment(line, segment))
            }
            document.insertString(document.length, "\n", styles.base(line))
            textPane.caretPosition = document.length
        }
    }

    /** Point size the console is drawn at; the test seam for "did the console follow". */
    internal fun fontSize(): Int = textPane.font.size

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
        textPane.font = Font(Font.MONOSPACED, Font.PLAIN, textSize.secondary)
        textPane.revalidate()
        textPane.repaint()
    }

    private companion object {
        /** Echo prefix for a submitted shell line; continuation lines use `...` and are skipped. */
        const val INPUT_PREFIX = ">>> "

        /**
         * Chars per event-loop turn. Large enough that ordinary output is still one insert,
         * small enough that the EDT gets a chance to paint between the pieces of a huge one.
         */
        const val CHUNK_CHARS = 32 * 1024

        const val COPY_SELECTION = "复制选中"
        const val COPY_ALL = "复制全部（含折叠内容）"
        const val COPY_VISIBLE = "复制可见部分"
        const val JUMP_TO = "转到 file:line"
        const val SQUEEZE = "压缩连续空行"
        const val SAVE_AS = "另存为…"
        const val FOLD_LONG = "折叠长输出"
    }
}
