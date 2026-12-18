package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Font
import java.awt.FontMetrics
import java.awt.image.BufferedImage
import java.awt.print.PageFormat
import java.awt.print.Paper
import java.awt.print.Printable

/**
 * Ticket A7. The printer is not the part that can be wrong — the page arithmetic is: where a
 * long line breaks, how many lines fit, and which page a job is asking for. Those are pure
 * functions here, and the one drawing path is exercised against a `BufferedImage` so it runs
 * with no printer installed.
 */
class PrintingTest {

    /** A5 landscape-ish body: 360 pt of printable width, 648 pt of height. */
    private val format = PageFormat().apply {
        paper = Paper().apply {
            setSize(612.0, 792.0)
            setImageableArea(72.0, 72.0, 360.0, 648.0)
        }
        orientation = PageFormat.PORTRAIT
    }

    private fun metrics(size: Int = 12): FontMetrics {
        val image = BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.font = Font(Font.MONOSPACED, Font.PLAIN, size)
        val metrics = g.fontMetrics
        g.dispose()
        return metrics
    }

    // ---- wrapping -----------------------------------------------------------

    @Test
    fun `a long line is wrapped at the last space that still fits`() {
        val text = "val result = listOf(1, 2, 3).map { it * 2 }.filter { it > 2 }.toList()"

        val lines = PrintLayout.wrap(text) { it.length <= 30 }

        assertTrue(lines.size > 1, "a line that does not fit has to become several: $lines")
        assertTrue(lines.all { it.length <= 30 }, "a line still over the limit: $lines")
        assertEquals(text, lines.joinToString(" "), "wrapping must not drop or reorder anything")
    }

    @Test
    fun `a word longer than the page is broken, not dropped`() {
        val text = "x".repeat(100)

        val lines = PrintLayout.wrap(text) { it.length <= 30 }

        assertEquals(listOf(30, 30, 30, 10), lines.map { it.length })
        assertEquals(text, lines.joinToString(""))
    }

    @Test
    fun `a tab becomes one indent width of spaces`() {
        val lines = PrintLayout.wrap("if (a)\treturn", tabWidth = 2) { true }

        assertEquals(listOf("if (a)  return"), lines)
    }

    @Test
    fun `a line that already fits is left exactly as it is`() {
        val lines = PrintLayout.wrap("val a = 1\nval b = 2", tabWidth = 4) { it.length <= 40 }

        assertEquals(listOf("val a = 1", "val b = 2"), lines, "short lines must keep their own break")
    }

    // ---- pagination ---------------------------------------------------------

    @Test
    fun `an empty document is one page, not none`() {
        assertEquals(1, PrintLayout.pages(emptyList(), 40).size)
    }

    @Test
    fun `a hundred and twenty lines are split into pages without losing one`() {
        val text = (1..120).joinToString("\n") { "line $it" }

        val pages = PrintLayout.pages(PrintLayout.wrap(text) { true }, 50)

        assertEquals(3, pages.size)
        assertEquals(120, pages.sumOf { it.size })
        assertEquals("line 1", pages[0].first())
        assertEquals("line 120", pages[2].last())
    }

    // ---- the document itself ------------------------------------------------

    @Test
    fun `the heading names the file`() {
        assertEquals("demo.kts", PrintLayout.header("demo.kts"))
    }

    @Test
    fun `a document with no file says it was never saved`() {
        assertEquals(PrintLayout.UNTITLED, PrintLayout.header(""))
        assertEquals(PrintLayout.UNTITLED, PrintLayout.header("   "))
    }

    @Test
    fun `the footing counts pages`() {
        assertEquals("第 2 页 / 共 3 页", PrintLayout.footer(2, 3))
    }

    @Test
    fun `a page the job does not have is refused instead of drawn`() {
        val document = PrintDocument("val a = 1\nval b = 2\n", "demo.kts", Font(Font.MONOSPACED, Font.PLAIN, 12))
        val image = BufferedImage(468, 648, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()

        try {
            assertEquals(Printable.PAGE_EXISTS, document.print(g, format, 0))
            assertEquals(Printable.NO_SUCH_PAGE, document.print(g, format, 9))
        } finally {
            g.dispose()
        }
    }

    @Test
    fun `the body is wrapped to what the paper can hold`() {
        val width = format.getImageableWidth()
        val document = PrintDocument(
            text = "val list = listOf(" + (1..80).joinToString(", ") + ")",
            title = "long.kts",
            font = Font(Font.MONOSPACED, Font.PLAIN, 10)
        )
        val metrics = metrics(10)

        val pages = document.pagesOf(metrics, format)

        assertTrue(pages.flatten().all { metrics.stringWidth(it) <= width }, "a line was wider than the sheet")
        assertTrue(pages.flatten().size > 1)
    }

    @Test
    fun `a long document needs more than one page at real metrics`() {
        val document = PrintDocument(
            text = (1..200).joinToString("\n") { "println(\"line $it\")" },
            title = "many.kts",
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        )

        assertTrue(document.pagesOf(metrics(12), format).size >= 2)
    }

    /**
     * The drawing path, exercised without a printer: a `BufferedImage` is a real `Graphics2D`
     * with real font metrics, so "the page was rendered without throwing and something landed
     * on it" is a claim this machine can actually make. Whether a *specific* printer picks up a
     * specific glyph is what the manual check on paper is for.
     */
    @Test
    fun `a page draws its body, heading and footing`() {
        val document = PrintDocument(
            text = "// 中文注释也不该是空白\nval a = 1",
            title = "中文.kts",
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        )
        val image = BufferedImage(468, 648, BufferedImage.TYPE_INT_RGB)
        val g = image.createGraphics()
        g.color = java.awt.Color.WHITE
        g.fillRect(0, 0, 468, 648)
        try {
            assertEquals(Printable.PAGE_EXISTS, document.print(g, format, 0))
        } finally {
            g.dispose()
        }

        val inked = (0 until 648).sumOf { y -> (0 until 468).count { x -> image.getRGB(x, y) != WHITE } }
        assertTrue(inked > 200, "the page came out blank ($inked inked pixels)")
    }

    @Test
    fun `pagination is computed once for every page of a job`() {
        val document = PrintDocument(
            text = (1..200).joinToString("\n") { "println(\"line $it\")" },
            title = "many.kts",
            font = Font(Font.MONOSPACED, Font.PLAIN, 12)
        )
        val image = BufferedImage(468, 648, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        try {
            assertEquals(Printable.PAGE_EXISTS, document.print(g, format, 0))
            assertEquals(1, document.layoutBuilds())
            assertEquals(Printable.PAGE_EXISTS, document.print(g, format, 1))
            assertEquals(1, document.layoutBuilds(), "each page re-wrapped the whole document")
        } finally {
            g.dispose()
        }
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
    }
}
