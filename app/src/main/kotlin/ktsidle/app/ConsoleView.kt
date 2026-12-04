package ktsidle.app

import java.awt.BorderLayout
import java.awt.Color
import java.awt.Cursor
import java.awt.Font
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.BorderFactory
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.text.AttributeSet
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument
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
class ConsoleView : JPanel(BorderLayout()), StructuredConsoleSink {

    /**
     * Called when the user clicks an echoed `>>>` line; the text is loaded back into the
     * shell input but never executed (ticket 03).
     */
    var onInputLineClicked: ((String) -> Unit)? = null

    /** Called when the user clicks a `file:line` fragment of a stack frame (ticket 04). */
    var onJumpRequested: ((JumpTarget) -> Unit)? = null

    private val textPane = JTextPane().apply {
        isEditable = false
        font = Font(Font.MONOSPACED, Font.PLAIN, 13)
        background = Color(0xFBFBFB)
        border = BorderFactory.createEmptyBorder(6, 8, 6, 8)
    }

    private val outputStyle = style(Color(0x1F1F1F))
    private val errorStyle = style(Color(0xB3261E))
    private val diagnosticStyle = style(Color(0xB3261E))
    private val frameStyle = style(Color(0x6B6B6B))
    private val frameLibraryStyle = style(Color(0x9A9A9A))
    private val inputStyle = style(Color(0x1565C0))
    private val noticeStyle = style(Color(0x6B6B6B))
    private val scrollPane = JScrollPane(textPane)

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

        textPane.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(e: MouseEvent) {
                if (!SwingUtilities.isLeftMouseButton(e)) return
                clickAt(textPane.viewToModel2D(e.point))
            }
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

    override fun appendOutput(text: String) = append(text, outputStyle)

    override fun appendError(text: String) = append(text, errorStyle)

    override fun appendDiagnostic(text: String) = append(text, diagnosticStyle)

    override fun appendDiagnostic(diagnostic: ScriptDiagnostic) {
        DiagnosticText.render(diagnostic).forEach { line -> append(line) }
    }

    override fun appendInput(text: String) = append(text, inputStyle)

    override fun appendNotice(text: String) = append(text, noticeStyle)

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
        return document.getCharacterElement(offset).attributes.getAttribute(JUMP) as? JumpTarget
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

    override fun clear() = runOnEdt {
        textPane.document.remove(0, textPane.document.length)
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
            document.remove(0, starts[starts.size - keep])
        }
    }

    /** Snapshot of everything shown so far. */
    fun text(): String = textPane.document.getText(0, textPane.document.length)

    private fun append(text: String, style: SimpleAttributeSet) {
        if (text.isEmpty()) return
        runOnEdt {
            val document: StyledDocument = textPane.styledDocument
            document.insertString(document.length, text, style)
            textPane.caretPosition = document.length
        }
    }

    /** One rendered diagnostic line; every segment may carry its own link. */
    private fun append(line: DiagnosticLine) {
        runOnEdt {
            val document: StyledDocument = textPane.styledDocument
            line.segments.forEach { segment ->
                document.insertString(document.length, segment.text, attributesFor(line, segment))
            }
            document.insertString(document.length, "\n", baseStyle(line))
            textPane.caretPosition = document.length
        }
    }

    private fun attributesFor(line: DiagnosticLine, segment: Segment): AttributeSet {
        val attributes = SimpleAttributeSet(baseStyle(line))
        val target = segment.target ?: return attributes
        StyleConstants.setForeground(attributes, LINK)
        StyleConstants.setUnderline(attributes, true)
        attributes.addAttribute(JUMP, target)
        return attributes
    }

    private fun baseStyle(line: DiagnosticLine): SimpleAttributeSet = when {
        line.isLibrary -> frameLibraryStyle
        line.isFrame -> frameStyle
        else -> diagnosticStyle
    }

    private fun style(color: Color) = SimpleAttributeSet().apply {
        StyleConstants.setForeground(this, color)
    }

    private companion object {
        /** Echo prefix for a submitted shell line; continuation lines use `...` and are skipped. */
        const val INPUT_PREFIX = ">>> "

        val LINK = Color(0x1565C0)

        /** Attribute key identifying a clickable fragment; invisible, never rendered. */
        val JUMP = Any()
    }
}
