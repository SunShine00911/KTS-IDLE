package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * Ticket v11-01. IDLE's `center()` (`editor.py:1051-1057`) is three lines of arithmetic, so
 * this is where the feature can actually be proven: the visible span and the caret's line go
 * in, the line that should become the top one comes out.
 *
 * `height = bot - top` is the number of *gaps* between the first and last visible line, which
 * is why a 20-row view has span 19 and the caret lands nine rows down rather than ten.
 */
class CenterInsertTest {

    @Test
    fun `the caret's line ends up in the middle of the view`() {
        // 20 rows visible (1..20), caret on line 100: 100 - 19/2 = 91.
        assertEquals(91, CenterInsert.topLine(caretLine = 100, firstVisible = 1, lastVisible = 20))
    }

    @Test
    fun `an odd span splits the same way IDLE's integer division does`() {
        // 21 rows: span 20, half 10 — truncation is IDLE's `height//2`, not rounding.
        assertEquals(90, CenterInsert.topLine(caretLine = 100, firstVisible = 1, lastVisible = 21))
    }

    @Test
    fun `a caret near the top does not scroll above the first line`() {
        assertEquals(1, CenterInsert.topLine(caretLine = 5, firstVisible = 1, lastVisible = 20))
        assertEquals(1, CenterInsert.topLine(caretLine = 1, firstVisible = 1, lastVisible = 20))
    }

    @Test
    fun `a span that cannot hold a line scrolls no further than the caret itself`() {
        // A one-pixel viewport reports the same line at both edges; centring must then be a
        // no-op rather than a jump upwards.
        assertEquals(42, CenterInsert.topLine(caretLine = 42, firstVisible = 42, lastVisible = 42))
        assertEquals(42, CenterInsert.topLine(caretLine = 42, firstVisible = 50, lastVisible = 42))
    }

    @Test
    fun `a document shorter than the view asks to scroll to a line it does not need`() {
        // All 30 lines visible with the caret on the last: span 29, half 14, so the rule says
        // 16 and the viewport clamps that back to the top on its own — IDLE's `yview` does the
        // same. Pinned here so a later "helpful" clamp inside the rule does not start
        // disagreeing with IDLE.
        assertEquals(16, CenterInsert.topLine(caretLine = 30, firstVisible = 1, lastVisible = 30))
    }
}
