package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The folding rule on its own (ADR-0046 §6): no text pane, no colours, just "which lines does
 * the console show".
 */
class ConsoleBufferTest {

    private fun buffer(vararg lines: String, foldAfter: Int = 10, headLines: Int = 1) =
        ConsoleBuffer(foldAfter, headLines).apply { lines.forEach { add(it + "\n", ConsoleLineStyle.Output) } }

    private fun numbered(count: Int) = (1..count).map { "line$it" }

    @Test
    fun `a short region is shown as it was written`() {
        val buffer = buffer(*numbered(10).toTypedArray())

        assertFalse(buffer.folded)
        assertEquals(10, buffer.size)
        assertEquals(buffer.fullText(), buffer.visibleText())
    }

    @Test
    fun `one line over the threshold folds`() {
        val buffer = buffer(*numbered(11).toTypedArray())

        assertTrue(buffer.folded)
        assertEquals(1, buffer.hiddenCount)
        assertEquals(11, buffer.size, "the model keeps every line")
    }

    /** Reading a long output means reading its end; the head is worth one line. */
    @Test
    fun `the head and the newest lines stay, the middle folds`() {
        val buffer = buffer(*numbered(100).toTypedArray())

        val shown = buffer.visible()
        assertEquals(1 + 1 + 9, shown.size, "head + hint + tail")
        assertEquals("line1\n", shown.first().text)
        assertEquals(ConsoleLineStyle.Hint, shown[1].style)
        assertEquals((92..100).map { "line$it\n" }, shown.drop(2).map { it.text })
    }

    @Test
    fun `the hint counts exactly what it hides`() {
        val buffer = buffer(*numbered(100).toTypedArray())

        assertEquals(90, buffer.hiddenCount)
        assertEquals(buffer.size - buffer.visible().size + 1, buffer.hiddenCount, "每折一行少一行，提示行补一个")
        assertTrue(ConsoleBuffer.hintText(90).contains("已折叠 90 行"), ConsoleBuffer.hintText(90))
    }

    @Test
    fun `expanding shows the original text, character for character`() {
        val buffer = buffer(*numbered(100).toTypedArray())
        val written = buffer.fullText()

        assertTrue(buffer.expand())

        assertFalse(buffer.folded)
        assertEquals(written, buffer.visibleText())
        assertEquals(100, buffer.visible().size)
    }

    @Test
    fun `collapsing after an expansion folds again`() {
        val buffer = buffer(*numbered(100).toTypedArray())
        buffer.expand()

        assertTrue(buffer.collapse())

        assertTrue(buffer.folded)
        assertEquals(90, buffer.hiddenCount)
    }

    /** Copy is the one place the hidden lines must not be missing (ADR-0046 §6). */
    @Test
    fun `copying the full text includes what the hint hides`() {
        val buffer = buffer(*numbered(100).toTypedArray())

        val copied = buffer.fullText()

        assertEquals(100, copied.count { it == '\n' })
        assertTrue(copied.contains("line50\n"), "a middle line went missing")
        assertFalse(copied.contains("已折叠"), copied.lines().take(3).toString())
    }

    @Test
    fun `copying only what is visible leaves the middle out`() {
        val buffer = buffer(*numbered(100).toTypedArray())

        val copied = buffer.visibleText()

        assertEquals(11, copied.count { it == '\n' }, "head + hint + tail")
        assertFalse(copied.contains("line50\n"))
        assertTrue(copied.contains("已折叠 90 行"), copied)
    }

    /**
     * The two limits are different things and can both be in force: the core stops sending at
     * 8 MB per stream (ADR-0042), and the console folds whatever did arrive.
     */
    @Test
    fun `a truncation line folds like any other and stays visible at the end`() {
        val buffer = ConsoleBuffer(10, 1).apply {
            (1..60).forEach { add("line$it\n", ConsoleLineStyle.Output) }
            add("……（本次输出过长，已省略后续输出）……\n", ConsoleLineStyle.Output)
        }

        assertTrue(buffer.folded)
        assertTrue(buffer.visibleText().contains("已省略后续输出"), buffer.visibleText())
        assertTrue(buffer.visibleText().contains("已折叠"), buffer.visibleText())
        assertEquals(61, buffer.fullText().count { it == '\n' })
    }

    @Test
    fun `stderr lines fold together with stdout, keeping their marks`() {
        val buffer = ConsoleBuffer(10, 1)
        repeat(6) { buffer.add("out$it\n", ConsoleLineStyle.Output) }
        buffer.add("warn\n", ConsoleLineStyle.Error)
        repeat(6) { buffer.add("out$it\n", ConsoleLineStyle.Output) }

        assertTrue(buffer.folded)
        assertEquals(ConsoleLineStyle.Error, buffer.visible().first { it.text == "warn\n" }.style)
    }

    @Test
    fun `a threshold that cannot hold a head and a tail is refused`() {
        assertTrue(
            runCatching { ConsoleBuffer(foldAfter = 2, headLines = 1) }.exceptionOrNull()
                is IllegalArgumentException
        )
    }

    /**
     * Squeeze (ticket v4-04) is the one action that edits the model: unlike folding, the
     * dropped lines are gone from [ConsoleBuffer.fullText] too.
     */
    @Test
    fun `squeezing drops repeated blank lines from the model`() {
        val buffer = buffer("a", "", "", "", "b", "", "c")

        assertTrue(buffer.squeeze())

        assertEquals("a\n\nb\n\nc\n", buffer.fullText())
    }

    @Test
    fun `squeezing a region with nothing to drop changes nothing`() {
        val buffer = buffer("a", "", "b")

        assertFalse(buffer.squeeze())

        assertEquals("a\n\nb\n", buffer.fullText())
    }
}
