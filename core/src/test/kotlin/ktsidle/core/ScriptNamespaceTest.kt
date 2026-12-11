package ktsidle.core

import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

/**
 * Reflection over a live in-process session (ADR-0050, ticket v6-01).
 *
 * One session for the class, declared one line at a time: the point of the first case is
 * that line 1 is still visible on line N. That is the tripwire for `$$earlierScripts` — a
 * synthetic field and a `Pair<KClass, instance>` history shape, neither of which is public
 * API. A Kotlin upgrade that changes either makes this class fail before anything else does.
 *
 * Measured on JDK 21, not the JDK 25 the spike used (ADR-0049). The reflection rules are the
 * same in both, but the bundled runtime is what ships; a package-private JDK class refusing
 * `setAccessible` is the behaviour this suite pins.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ScriptNamespaceTest {

    private val session = DefaultKtsSession()
    private val path = File(System.getProperty("java.io.tmpdir"), "ktsidle-namespace.kts").absolutePath

    @BeforeAll
    fun declareTheSession() {
        listOf(
            "val greeting = \"hello\"",
            "var hits = 0",
            """fun bump(): Int { hits += 1; println("SIDE-EFFECT"); return hits }""",
            "data class Point(val x: Int, val y: Int)",
            "fun greet(name: String, times: Int = 1): String = name.repeat(times)",
            "val p = Point(3, 4)",
            "val xs = listOf(1, 2, 3)",
            "val numbers = intArrayOf(1, 2)",
            "val `my value` = 7"
        ).forEach { line ->
            val result = session.executeScript(line, path)
            assertTrue(result.errors.isEmpty(), "declaration failed: $line -> ${result.errors}")
        }
        // An expression line is what leaves `res0` / `getRes0` behind; without one the
        // machine-name filter would pass for the wrong reason.
        session.evaluate("greeting.length")
    }

    @Test
    fun `a name declared on the first line is visible from the last`() {
        val names = session.complete("")

        assertTrue("greeting" in names, "first line's val must survive later lines: $names")
        assertTrue("bump" in names, "a script fun declared earlier must be visible: $names")
        assertTrue("my value" in names, "a backticked val is a name like any other: $names")
    }

    @Test
    fun `repl result slots and the earlier-scripts array are not candidates`() {
        val names = session.complete("")

        assertFalse(names.any { it.matches(Regex("(get)?res\\d+")) }, "result slots leaked: $names")
        assertFalse("main" in names, "main is plumbing, not a user name: $names")
        assertFalse(names.any { it.contains("earlierScripts") }, "the synthetic field leaked: $names")
    }

    @Test
    fun `a declared class is a candidate and its members resolve`() {
        val names = session.complete("")
        val members = session.complete("p")

        assertTrue("Point" in names, "data class declarations belong in the namespace: $names")
        assertTrue("x" in members && "y" in members, "Point's properties must be readable: $members")
    }

    @Test
    fun `a package-private list class resolves through its interface`() {
        // listOf(1,2,3) is Arrays$ArrayList: JDK 21 refuses to make it accessible.
        assertTrue("size" in session.complete("xs"))
    }

    @Test
    fun `an array answers no members`() {
        assertTrue(session.complete("numbers").isEmpty())
    }

    @Test
    fun `a call-style qualifier answers nothing and runs nothing`() {
        val before = session.evaluate("hits").value

        assertTrue(session.complete("bump()").isEmpty())
        assertTrue(session.complete("xs.filter { it > 1 }").isEmpty())
        assertEquals(before, session.evaluate("hits").value, "completion must not execute user code")
    }

    @Test
    fun `a backticked identifier resolves`() {
        assertTrue(session.complete("`my value`").isNotEmpty())
    }

    @Test
    fun `a user function's tip names its parameters and not the receiver`() {
        val tip = session.callTip("greet")

        assertTrue(tip != null && tip.startsWith("fun greet("), "expected a kotlin signature, got $tip")
        assertTrue(tip!!.contains("name: String"), tip)
        assertTrue(tip.contains("times: Int = …"), tip)
        assertFalse(tip.contains("receiver"), tip)
    }

    @Test
    fun `a library method degrades to an empty parameter list`() {
        val tip = session.callTip("greeting.substring")

        assertTrue(tip != null && tip.startsWith("substring("), "expected the degraded form, got $tip")
    }

    @Test
    fun `a declared class as callee degrades to its name`() {
        assertEquals("Point(...)", session.callTip("Point"))
    }

    @Test
    fun `a property is not callable`() {
        assertNull(session.callTip("greeting"))
    }
}
