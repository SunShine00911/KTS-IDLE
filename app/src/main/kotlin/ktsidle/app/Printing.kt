package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import ktsidle.app.editor.IndentStyle
import java.awt.Color
import java.awt.Font
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.geom.Rectangle2D
import java.awt.print.PageFormat
import java.awt.print.Printable
import java.awt.print.PrinterException
import java.awt.print.PrinterJob

/**
 * Printing the document in front (ticket A7, IDLE's `iomenu.print_window`).
 *
 * IDLE saves a temporary file and hands the name to the system's print command — which needs
 * `notepad` to exist, needs a file association, and needs the document on disk first, so an
 * unsaved document gets written somewhere just to be printed and then has to be remembered
 * for cleanup. [PrinterJob] reads the text straight out of the buffer instead, so a document
 * nobody has saved can still be printed, and none of it depends on what the OS would open
 * with.
 */
internal object PrintLayout {

    /** What the heading says when the document has no file to be named after (current UI language). */
    val UNTITLED: String get() = UiText.current["print.untitled"]

    /** Heading drawn above the body: the file's name, or what to call a document with none. */
    fun header(title: String, text: AppText = UiText.current): String =
        title.trim().ifEmpty { text["print.untitled"] }

    /** Footing: which page of how many. A single sheet says so too — otherwise nothing does. */
    fun footer(page: Int, total: Int, text: AppText = UiText.current): String =
        text.format("print.footer", page, total)

    /**
     * [text] cut into printed lines, each satisfying [fits].
     *
     * A tab becomes [tabWidth] spaces: on paper the paper is the tab stop, and letting the
     * printer decide would put one more interpretation of "how wide is a tab" between the
     * editor and the page.
     *
     * Long lines are **wrapped**, never truncated. A line that does not fit is broken at the
     * last space that still fits; a word longer than the page is broken between characters,
     * because dropping it would lose content the user asked to print.
     */
    fun wrap(text: String, tabWidth: Int = IndentStyle.DEFAULT, fits: (String) -> Boolean): List<String> {
        val expanded = text.replace("\t", " ".repeat(tabWidth.coerceAtLeast(1)))
        return expanded.split('\n').flatMap { source -> wrapLine(source.trimEnd('\r'), fits) }
    }

    private fun wrapLine(line: String, fits: (String) -> Boolean): List<String> {
        if (fits(line)) return listOf(line)
        val out = mutableListOf<String>()
        var rest = line
        while (rest.isNotEmpty()) {
            val cut = breakPoint(rest, fits)
            out += rest.substring(0, cut).trimEnd()
            rest = rest.substring(cut)
        }
        return out
    }

    /** Where to cut [line]: after the last space that still fits, else inside the long word. */
    private fun breakPoint(line: String, fits: (String) -> Boolean): Int {
        val limit = longestFitting(line, fits)
        if (limit >= line.length) return line.length
        val space = line.lastIndexOf(' ', (limit - 1).coerceAtLeast(0))
        return if (space > 0) space + 1 else limit.coerceAtLeast(1)
    }

    /**
     * The longest prefix of [line] that fits. Binary search, because a document is allowed a
     * single line of a hundred thousand characters and a linear scan per character would make
     * printing it quadratic.
     */
    private fun longestFitting(line: String, fits: (String) -> Boolean): Int {
        var low = 1
        var high = line.length
        var best = 0
        while (low <= high) {
            val mid = (low + high) / 2
            if (fits(line.substring(0, mid))) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }

    /**
     * [lines] cut into pages of [perPage].
     *
     * An empty document is still one page: the rectangle a printer is asked to render has to
     * exist, and `Printable` has no way to say "nothing to print".
     */
    fun pages(lines: List<String>, perPage: Int): List<List<String>> {
        val size = perPage.coerceAtLeast(1)
        return if (lines.isEmpty()) listOf(emptyList()) else lines.chunked(size)
    }
}

/**
 * One document as a [Printable]: wrapped to the paper it is given, headed by the file name,
 * footed by the page number.
 *
 * The body is printed without line numbers. Those are a cursor's navigation aid on screen; on
 * paper they would read as if the source contained them.
 *
 * The font is passed in rather than chosen here: the page should look like the editor the user
 * was just reading, and the editor already knows its own family and size.
 */
internal class PrintDocument(
    val text: String,
    val title: String,
    private val font: Font,
    private val tabWidth: Int = IndentStyle.DEFAULT,
    private val labels: AppText = UiText.current
) : Printable {

    override fun print(graphics: Graphics, format: PageFormat, pageIndex: Int): Int {
        val g = graphics.create() as Graphics2D
        return try {
            g.font = font
            // Black ink, said out loud: the copy inherits whatever the caller was painting
            // with, and a document does not. (We print the text without highlighting, so
            // there is nothing to carry over — themes are a deferred item in the ledger.)
            g.color = Color.BLACK
            val metrics = g.fontMetrics
            val pages = pagesOf(metrics, format)
            if (pageIndex !in pages.indices) return Printable.NO_SUCH_PAGE
            draw(g, metrics, format, pages, pageIndex)
            Printable.PAGE_EXISTS
        } finally {
            g.dispose()
        }
    }

    /** Inputs that decide wrapping and pagination; a new job with new paper/font recomputes. */
    private data class LayoutKey(
        val font: Font,
        val width: Double,
        val height: Double,
        val x: Double,
        val y: Double,
        val metricHeight: Int,
        val ascent: Int,
        val descent: Int,
        val leading: Int,
        val maxAdvance: Int,
        val probeWidth: Int
    )

    private val layoutLock = Any()
    private var cachedLayout: Pair<LayoutKey, List<List<String>>>? = null
    private var layoutBuilds = 0

    /**
     * Every page's lines for this paper and these font metrics. Separate from [print] so the
     * pagination — the part that can be wrong — is checkable without a printer: a test renders
     * into a `BufferedImage`, hands over its metrics and a known [PageFormat], and counts pages.
     *
     * The result is cached for the job's repeated `print(..., pageIndex)` calls: a printer
     * asks for each page in turn, and re-wrapping the whole document for every sheet made a
     * long document quadratic in the number of pages.
     */
    internal fun pagesOf(metrics: FontMetrics, format: PageFormat): List<List<String>> {
        val area = areaOf(format)
        val key = LayoutKey(
            font = font,
            width = area.width,
            height = area.height,
            x = area.x,
            y = area.y,
            metricHeight = metrics.height,
            ascent = metrics.ascent,
            descent = metrics.descent,
            leading = metrics.leading,
            maxAdvance = metrics.maxAdvance,
            probeWidth = metrics.stringWidth("Mg ")
        )
        synchronized(layoutLock) {
            cachedLayout?.let { (cachedKey, pages) -> if (cachedKey == key) return pages }
            val width = area.width
            val wrapped = PrintLayout.wrap(text, tabWidth) { line -> metrics.stringWidth(line) <= width }
            val pages = PrintLayout.pages(wrapped, linesPerPage(metrics, format))
            cachedLayout = key to pages
            layoutBuilds += 1
            return pages
        }
    }

    /** Test seam: how many times the whole document was wrapped and paginated. */
    internal fun layoutBuilds(): Int = synchronized(layoutLock) { layoutBuilds }

    private fun linesPerPage(metrics: FontMetrics, format: PageFormat): Int {
        val body = areaOf(format).height - metrics.height * RESERVED_LINES
        return (body / metrics.height).toInt().coerceAtLeast(1)
    }

    /** The part of the sheet the printer can actually put ink on. */
    private fun areaOf(format: PageFormat) = Rectangle2D.Double(
        format.getImageableX(),
        format.getImageableY(),
        format.getImageableWidth(),
        format.getImageableHeight()
    )

    private fun draw(
        g: Graphics2D,
        metrics: FontMetrics,
        format: PageFormat,
        pages: List<List<String>>,
        pageIndex: Int
    ) {
        val area = areaOf(format)
        val lineHeight = metrics.height.toFloat()
        val left = area.x.toFloat()
        val headerBaseline = area.y.toFloat() + metrics.ascent
        g.drawString(PrintLayout.header(title, labels), left, headerBaseline)

        val footer = PrintLayout.footer(pageIndex + 1, pages.size, labels)
        val footerBaseline = area.y.toFloat() + area.height.toFloat() - metrics.descent
        g.drawString(footer, (area.x + area.width - metrics.stringWidth(footer)).toFloat(), footerBaseline)

        var baseline = headerBaseline + lineHeight * HEADER_LINES
        for (line in pages[pageIndex]) {
            baseline += lineHeight
            g.drawString(line, left, baseline)
        }
    }

    private companion object {
        /** Heading sits one line above the body, with a half line of air under it. */
        const val HEADER_LINES = 1.5f

        /** Space kept for the footing under the last body line. */
        const val FOOTER_LINES = 1.5f

        const val RESERVED_LINES = HEADER_LINES + FOOTER_LINES
    }
}

/**
 * What the panel needs from a printer: ask, then print.
 *
 * An interface rather than `PrinterJob` itself because a test has no printer and no desktop —
 * `printDialog()` there would either hang or throw, and neither proves anything about the
 * document the panel built.
 */
internal interface Printer {

    /** Shows the system dialog; false means the user cancelled, which is not an error. */
    fun confirm(): Boolean

    /** Hands [document] to the job; a driver that refuses throws [PrinterException]. */
    fun print(document: PrintDocument)
}

/** The real thing. Asking for the job throws on a machine with no printing subsystem at all. */
internal class SystemPrinter(private val job: PrinterJob = PrinterJob.getPrinterJob()) : Printer {

    override fun confirm(): Boolean = job.printDialog()

    override fun print(document: PrintDocument) {
        job.setPrintable(document)
        job.print()
    }
}
