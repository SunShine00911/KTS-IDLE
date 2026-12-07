package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Tickets 42-43: where Home lands, and how far Backspace goes. */
class CaretMotionTest {

    // ---- Home (ticket 42) ---------------------------------------------------

    @Test
    fun `home from the end of an indented line lands on the first non-blank`() {
        val text = "        val x = 1"

        assertEquals(8, CaretMotion.homeTarget(text, text.length))
    }

    @Test
    fun `home at the first non-blank goes to the line start`() {
        val text = "        val x = 1"

        assertEquals(0, CaretMotion.homeTarget(text, 8))
    }

    @Test
    fun `home inside the indentation moves right, not left`() {
        val text = "        val x = 1"

        assertEquals(8, CaretMotion.homeTarget(text, 3), "a caret in the indent has not arrived yet")
    }

    @Test
    fun `home on a whitespace-only line ends on the last blank, then the line start`() {
        val text = "        \nnext"

        assertEquals(8, CaretMotion.homeTarget(text, 0))
        assertEquals(0, CaretMotion.homeTarget(text, 8))
    }

    @Test
    fun `home is per line and ignores the ones around it`() {
        val text = "    a\n  b\n\tc"

        assertEquals(6, CaretMotion.homeTarget(text, 8), "at 'b', so the second press reaches the line start")
        assertEquals(8, CaretMotion.homeTarget(text, 9), "the end of line 2 lands on 'b'")
        assertEquals(10, CaretMotion.homeTarget(text, 11), "at 'c', one tab after the line start")
        assertEquals(11, CaretMotion.homeTarget(text, 12), "past the end lands on 'c'")
    }

    @Test
    fun `home on an empty document stays at zero`() {
        assertEquals(0, CaretMotion.homeTarget("", 0))
    }

    // ---- Backspace (ticket 43) ----------------------------------------------

    @Test
    fun `backspace at an indent stop backs out one level`() {
        val plan = CaretMotion.backspacePlan("        x", 8)

        assertEquals(4, plan?.from)
        assertEquals(8, plan?.to)
    }

    @Test
    fun `backspace from the first stop goes to the line start`() {
        val plan = CaretMotion.backspacePlan("    x", 4)

        assertEquals(0, plan?.from)
        assertEquals(4, plan?.to)
    }

    @Test
    fun `backspace past a stop backs out to that stop, not a whole level`() {
        assertEquals(4, CaretMotion.backspacePlan("     x", 5)?.from, "five blanks land on four")
        assertEquals(4, CaretMotion.backspacePlan("      x", 6)?.from, "six blanks land on four")
        assertEquals(4, CaretMotion.backspacePlan("       x", 7)?.from, "seven blanks land on four")
    }

    @Test
    fun `backspace over a tab deletes it whole`() {
        val plan = CaretMotion.backspacePlan("\tx", 1)

        assertEquals(0, plan?.from)
    }

    @Test
    fun `backspace after a tab and blanks lands on that tab's stop`() {
        val plan = CaretMotion.backspacePlan("\t  x", 3)

        assertEquals(1, plan?.from, "width 6 backs out to the tab, which is already at 4")
    }

    @Test
    fun `backspace over a tab followed by its own stop deletes both`() {
        // Five blanks then a tab: width 8, one stop back is 4, so the tab and one blank go.
        val plan = CaretMotion.backspacePlan("     \tx", 6)

        assertEquals(4, plan?.from)
    }

    @Test
    fun `backspace after a real character is left to the default action`() {
        assertNull(CaretMotion.backspacePlan("val a = 1", 10), "the end of the line")
        assertNull(CaretMotion.backspacePlan("val a = 1", 2), "mid-line, characters before the caret")
    }

    @Test
    fun `backspace at the start of a line joins with the previous one`() {
        assertNull(CaretMotion.backspacePlan("a\n    b", 2))
    }

    @Test
    fun `backspace at the very start of the document does nothing`() {
        assertNull(CaretMotion.backspacePlan("    a", 0))
    }
}
