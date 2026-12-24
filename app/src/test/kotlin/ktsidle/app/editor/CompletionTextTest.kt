package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Reading the caret's context (tickets v6-02/03): pure text, no Swing. */
class CompletionTextTest {

    @Test
    fun `a trailing dot asks for members of the chain before it`() {
        val at = CompletionText.completionAt("greeting.", 9)

        assertEquals(CompletionAt("greeting", "", 9, 9), at)
    }

    @Test
    fun `a partially typed member keeps the prefix and the qualifier`() {
        val at = CompletionText.completionAt("p.xy", 4)

        assertEquals("p", at?.qualifier)
        assertEquals("xy", at?.prefix)
        assertEquals(2, at?.start)
    }

    @Test
    fun `a bare prefix asks the session namespace`() {
        val at = CompletionText.completionAt("gre", 3)

        assertEquals("", at?.qualifier)
        assertEquals("gre", at?.prefix)
        assertEquals(0, at?.start)
    }

    @Test
    fun `an empty line is a valid empty query`() {
        assertEquals(CompletionAt("", "", 0, 0), CompletionText.completionAt("", 0))
    }

    @Test
    fun `a call-style chain asks nothing`() {
        assertNull(CompletionText.completionAt("foo().", 6))
        assertNull(CompletionText.completionAt("bump().", 7))
    }

    @Test
    fun `a caret inside a string or comment asks nothing`() {
        assertNull(CompletionText.completionAt("\"gre", 4))
        assertNull(CompletionText.completionAt("// gre", 6))
        assertNull(CompletionText.completionAt("/* gre", 6))
        // A template is still text: ${|} asks nothing (ticket v9-02 keeps the behaviour).
        assertNull(CompletionText.completionAt("\"\${x}\"", 3))
    }

    @Test
    fun `a backticked receiver is part of the chain`() {
        val at = CompletionText.completionAt("`my value`.", 11)

        assertEquals("`my value`", at?.qualifier)
    }

    @Test
    fun `a safe call chain offers members and a call tip`() {
        val at = CompletionText.completionAt("p?.xy", 5)

        assertEquals("p", at?.qualifier)
        assertEquals("xy", at?.prefix)
        assertEquals(3, at?.start)
        assertEquals(CompletionAt("p", "", 3, 3), CompletionText.completionAt("p?.", 3))
        assertEquals(CompletionAt("p.a", "xy", 6, 8), CompletionText.completionAt("p?.a?.xy", 8))
        assertEquals("p.greet", CompletionText.calleeAt("p?.greet(", 9))
        assertEquals("p.a.greet", CompletionText.calleeAt("p?.a?.greet(", 12))
        assertEquals("`my?value`", CompletionText.completionAt("`my?value`.", 11)?.qualifier)
        assertNull(CompletionText.completionAt("p?", 2))
        assertNull(CompletionText.completionAt("p??.", 4))
        assertNull(CompletionText.calleeAt("foo()?.greet(", 13))
    }

    @Test
    fun `a call tip reads the callee before the open parenthesis`() {
        assertEquals("greet", CompletionText.calleeAt("greet(", 6))
        assertEquals("p.greet", CompletionText.calleeAt("p.greet(", 8))
        assertEquals("`my fun`", CompletionText.calleeAt("`my fun`(", 9))
    }

    @Test
    fun `a call tip ignores calls, strings and comments`() {
        assertNull(CompletionText.calleeAt("foo().greet(", 12))
        assertNull(CompletionText.calleeAt("\"greet(", 7))
        assertNull(CompletionText.calleeAt("greet", 5))
        assertNull(CompletionText.calleeAt("(1 + 2)", 7))
    }
}
