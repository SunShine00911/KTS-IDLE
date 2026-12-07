package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Ticket 44: which bracket pairs with the one next to the caret. */
class BracketMatchTest {

    @Test
    fun `a caret just after an opener finds its closer`() {
        assertEquals(1 to 3, BracketMatch.pairAround("f(a)", 2))
    }

    @Test
    fun `a caret just after a closer finds its opener`() {
        assertEquals(1 to 3, BracketMatch.pairAround("f(a)", 4))
    }

    @Test
    fun `a caret in front of an opener looks right, not left`() {
        assertEquals(1 to 3, BracketMatch.pairAround("f(a)", 1), "caret before the '(' pairs it forward")
    }

    @Test
    fun `nesting pairs the innermost bracket, not the outermost`() {
        val text = "f(g(h(x)))"

        assertEquals(3 to 8, BracketMatch.pairAround(text, 4), "the 'h(x)' call, not the whole chain")
        assertEquals(5 to 7, BracketMatch.pairAround(text, 7), "the innermost pair")
    }

    @Test
    fun `square and curly brackets pair as well`() {
        val text = "val a = listOf(1)[0]"

        assertEquals(17 to 19, BracketMatch.pairAround(text, 18), "the index brackets")
        assertEquals(14 to 16, BracketMatch.pairAround(text, 15), "the call brackets")

        val block = "if (a) { b }"
        assertEquals(3 to 5, BracketMatch.pairAround(block, 6), "the condition")
        assertEquals(7 to 11, BracketMatch.pairAround(block, 8), "the block")
    }

    @Test
    fun `a bracket inside a string is not a pair`() {
        val text = "val s = \"(x)\""

        assertNull(BracketMatch.pairAround(text, 11), "the ')' inside the literal")
        assertNull(BracketMatch.pairAround(text, 10), "the '(' inside the literal")
        assertEquals(5, literalMask(text).count { it }, "the literal is five characters wide")
    }

    @Test
    fun `a bracket inside a comment is not a pair`() {
        assertNull(BracketMatch.pairAround("// (x)\nval a = 1", 5))
    }

    @Test
    fun `an unpaired bracket pairs with nothing`() {
        assertNull(BracketMatch.pairAround("f(a", 2))
    }

    @Test
    fun `a caret away from any bracket returns null`() {
        assertNull(BracketMatch.pairAround("val a = 1", 5))
        assertNull(BracketMatch.pairAround("", 0))
    }

    @Test
    fun `a closer does not close itself when the scan starts on it`() {
        assertEquals(8 to 14, BracketMatch.pairAround("val a = (1 + 2)", 15))
    }
}
