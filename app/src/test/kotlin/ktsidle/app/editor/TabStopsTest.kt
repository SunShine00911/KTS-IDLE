package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * ADR-0045: the width stopped being a constant in two places and became one number both the
 * column arithmetic and the backspace step read.
 *
 * The cases are the three widths the dialog offers, plus what "a tab ends on a stop" means at
 * each of them — that equality is the whole reason any arbitrary width was refused.
 */
class TabStopsTest {

    @Test
    fun `a tab advances to the next stop of its width`() {
        assertEquals(4, TabStops.width("\t", 4))
        assertEquals(4, TabStops.width(" \t", 4), "three spaces and a tab is still the first stop")
        assertEquals(8, TabStops.width("     \t", 4), "past the stop, the next one")
    }

    @Test
    fun `at width two a tab is two columns`() {
        assertEquals(2, TabStops.width("\t", 2))
        assertEquals(2, TabStops.width(" \t", 2))
        assertEquals(4, TabStops.width("   \t", 2))
    }

    @Test
    fun `at width eight a tab is eight columns`() {
        assertEquals(8, TabStops.width("\t", 8))
        assertEquals(8, TabStops.width("       \t", 8))
        assertEquals(16, TabStops.width("\t\t", 8))
    }

    @Test
    fun `spaces are one column each whatever the width is`() {
        for (stop in IndentStyle.ALLOWED) {
            assertEquals(4, TabStops.width("    ", stop))
        }
    }

    @Test
    fun `the default is four so no caller has to restate it`() {
        assertEquals(4, TabStops.width("\t"))
        assertEquals(3, TabStops.width("   "), "spaces are counted one by one, not rounded to a stop")
        assertEquals(IndentStyle.DEFAULT, TabStops.width("\t"))
    }

    // ---- the backspace step follows the same number -------------------------

    @Test
    fun `at width two one backspace backs out two columns`() {
        assertEquals(CaretMotion.BackspacePlan(2, 4), CaretMotion.backspacePlan("    x", 4, 2))
    }

    @Test
    fun `at width eight one backspace backs out a whole level`() {
        assertEquals(CaretMotion.BackspacePlan(0, 8), CaretMotion.backspacePlan("        x", 8, 8))
        assertEquals(CaretMotion.BackspacePlan(8, 16), CaretMotion.backspacePlan("                x", 16, 8))
    }

    // ---- the Tab key pads to the next stop (ticket v5-08) -------------------

    /**
     * IDLE's `smart_indent_event` does two different things depending on what is to the left:
     * one full level after whitespace, `n - column % n` spaces after text. Only the second one
     * was missing here: a fixed unit drifts a column further off at every press.
     */
    @Test
    fun `padding fills to the next stop, and a full unit when already on one`() {
        assertEquals(4, TabStops.padTo("", 4).length, "column 0 is a stop")
        assertEquals(4, TabStops.padTo("    ", 4).length, "on a stop: one full unit, like IDLE's n - 0 % n")
        assertEquals(3, TabStops.padTo("val a = 1", 4).length, "column 9 pads by 3, to column 12")
        assertEquals(4, TabStops.padTo("  ab", 4).length, "column 4 is a stop")
    }

    @Test
    fun `padding counts a real tab by the column it advances to`() {
        assertEquals(4, TabStops.padTo(" \t", 4).length, "the tab lands on column 4, a stop")
        assertEquals(2, TabStops.padTo(" \tab", 4).length, "column 6 pads by 2, to column 8")
    }

    @Test
    fun `padding follows the width the caller chose`() {
        assertEquals(7, TabStops.padTo("val a = 1", 8).length, "column 9 pads to column 16 at width 8")
        assertEquals(1, TabStops.padTo("val a = 1", 2).length, "column 9 pads to column 10 at width 2")
    }
}
