package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalTime

/**
 * The run header is the only place a past run can be reconstructed from (ticket 27): the
 * arguments are part of "what did I just run", so they belong in it.
 */
class RunBlocksTest {

    private val at = LocalTime.of(23, 53, 7)

    @Test
    fun `a run with arguments shows them under the header`() {
        val header = RunBlocks.header(RunBlocks.Action.Run, "demo.kts", listOf("--input", "a.txt"), at)

        assertTrue(header.startsWith("—— 运行 demo.kts  23:53:07 ——\n"), header)
        assertTrue("   args=[\"--input\", \"a.txt\"]\n" in header, header)
    }

    @Test
    fun `a run without arguments reads exactly as before`() {
        assertEquals("—— 运行 demo.kts  23:53:07 ——\n", RunBlocks.header("demo.kts", at))
    }

    @Test
    fun `long argument lists are cut but still read as a list`() {
        val many = (1..20).map { "argument-$it" }

        val rendered = RunBlocks.arguments(many)

        assertTrue("…]" in rendered, rendered)
        assertTrue(rendered.length <= 62, "the header is a line, not a paragraph: ${rendered.length}")
        assertTrue(rendered.startsWith("["), rendered)
    }

    @Test
    fun `quotes and backslashes are escaped, not swallowed`() {
        val rendered = RunBlocks.arguments(listOf("""C:\temp\a b""", """say "hi""""))

        assertEquals("""["C:\\temp\\a b", "say \"hi\""]""", rendered)
    }

    @Test
    fun `check headers take no arguments`() {
        val header = RunBlocks.header(RunBlocks.Action.Check, "demo.kts", emptyList(), at)

        assertTrue(header.startsWith("—— 检查 demo.kts  23:53:07"), header)
        assertTrue("args=" !in header, header)
    }
}
