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
 *
 * Tickets v10-01 add cases that **run snippets**. Each of those owns a session created inside
 * the test method: the REPL engine is thread-affine and every case runs on its own thread
 * (`separate_thread` in the build), so a session declared in `@BeforeAll` may only be read
 * through reflection — compiling in it cross-thread dies in `psi2ir` (v2-31).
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

    // ---- v10-01: the positive half of the completion matrix (ADR-0054 decision C) ----

    @Test
    fun `a named receiver answers the members it has`() {
        // ki's case uses a string literal receiver; our chain reader only follows identifier
        // chains, so the fixture's `greeting` is the equivalent. No `type` assertion: a
        // Complete response carries names, not types.
        val members = session.complete("greeting")

        assertEquals(listOf("length"), members.filter { it.startsWith("len") })
        assertTrue("substring" in members, "String members must be readable: $members")
    }

    @Test
    fun `members of a value do not include extensions`() {
        // The other half of ki's `allMembersAfterDot`: the member table itself is complete,
        // it simply cannot contain extension functions — they are static helpers, not members.
        val members = session.complete("greeting")

        assertTrue("length" in members && "substring" in members, "members must still be there: $members")
        assertFalse(
            members.any { it in setOf("let", "run", "also", "takeIf", "uppercase") },
            "extensions are not JVM members: $members"
        )
    }

    @Test
    fun `completion leaves the history where it was`() {
        // A throwaway session: the shared one already has `res0` from the fixture, so slot
        // numbers would otherwise depend on which case ran first.
        val fresh = DefaultKtsSession()

        assertTrue(fresh.evaluate("1 + 1").errors.isEmpty())
        repeat(3) {
            fresh.complete("")
            fresh.complete("greeting")
        }
        val next = fresh.evaluate("2 + 2")

        assertEquals("4", next.value, "the next evaluation must still answer what the user wrote")
        assertTrue(next.errors.isEmpty(), "completion pushed the history off its rails: ${next.errors}")
        val echo = fresh.evaluate("res1")
        assertTrue(echo.errors.isEmpty(), "res1 should be the 2 + 2 result: ${echo.errors}")
        assertEquals("4", echo.value, "completion consumed a result slot")

        assertTrue(fresh.complete("val local = 1").isEmpty())
        assertTrue(fresh.evaluate("local").errors.isNotEmpty(), "a name that only exists in typed text was compiled")
    }

    @Test
    fun `a failed snippet leaves no name behind`() {
        // Its own session: the REPL engine is thread-affine and every case runs on a thread
        // of its own (`separate_thread` in the build), so a session declared in @BeforeAll
        // must never compile. Reflection is fine; running a snippet is not (v2-31).
        val fresh = DefaultKtsSession()
        val path = tempPath("failure")

        val bad = fresh.executeScript("val broken: Int = \"s\"", path)

        assertTrue(bad.errors.isNotEmpty(), "the type mismatch must be reported")

        assertFalse("broken" in fresh.complete(""), "a failed declaration is not a name")

        val good = fresh.executeScript("val fixed = 1", path)

        assertTrue(good.errors.isEmpty(), "the session must still work after a failure: ${good.errors}")
        assertTrue("fixed" in fresh.complete(""), "a declaration after the failure must be visible")
    }

    @Test
    fun `two sessions answer from their own history`() {
        val first = DefaultKtsSession()
        val second = DefaultKtsSession()
        assertTrue(first.executeScript("val firstOnly = 1", tempPath("first")).errors.isEmpty())
        assertTrue(second.executeScript("val secondOnly = 2", tempPath("second")).errors.isEmpty())

        assertTrue("firstOnly" in first.complete(""))
        assertFalse("secondOnly" in first.complete(""), "a name from the other shell leaked in")
        assertTrue("secondOnly" in second.complete(""))
        assertFalse("firstOnly" in second.complete(""), "a name from the other shell leaked in")
    }

    private fun tempPath(name: String) =
        File(System.getProperty("java.io.tmpdir"), "ktsidle-matrix-$name.kts").absolutePath

    // ---- v10-03: known gaps, as negative assertions (ADR-0054 decision C) ----
    //
    // These are tripwires, not regressions: they are green because the server answers
    // "nothing", and they turn red only when the candidate source changes (K2, a compile
    // probe, a type table). A red one means "go read ADR-0050 and ADR-0054 before fixing".

    @Test
    fun `gapNoExtensionCompletion`() {
        val members = session.complete("xs")

        assertTrue("size" in members, "the member table itself must still work: $members")
        assertFalse(
            members.any { it in setOf("map", "filter", "mapNotNull", "sorted", "take") },
            "extension functions are not JVM members: $members"
        )
    }

    @Test
    fun `gapNoDeclaredExtensionOnReceiver`() {
        // An extension declared in the session compiles to a method of the script class, so
        // it is never a member of the receiver. Its own session, for the thread-affine reason
        // above; `shout` may also appear at top level as a bare script method, which is not
        // what this case is about.
        val fresh = DefaultKtsSession()
        val path = tempPath("extension")
        assertTrue(fresh.executeScript("val greeting = \"hello\"", path).errors.isEmpty())
        assertTrue(fresh.executeScript("fun String.shout() = uppercase() + \"!\"", path).errors.isEmpty())

        assertFalse("shout" in fresh.complete("greeting"), "an extension in history is not a receiver member")
    }

    @Test
    fun `gapNoClassifiers`() {
        assertTrue("Point" in session.complete(""), "the namespace itself must work")
        assertFalse("StringBuilder" in session.complete(""), "the namespace holds no type table")
        assertTrue(session.complete("StringBuilder").isEmpty(), "a type name is not a value")
    }

    @Test
    fun `gapNoPackageQualifiers`() {
        assertTrue("greeting" in session.complete(""), "the namespace itself must work")
        assertTrue(session.complete("java.util").isEmpty(), "a package is not a value")
        assertTrue(session.complete("kotlin.math").isEmpty(), "a package is not a value")
    }

    @Test
    fun `gapNoStaticMembers`() {
        assertTrue("Point" in session.complete(""), "a declared class is still a candidate")
        assertTrue(session.complete("Integer").isEmpty(), "a class name has no static members on this path")
        assertTrue(session.complete("Point").isEmpty(), "even a declared class: the qualifier must be a value")
    }

    @Test
    fun `gapNoNullableReceiverSupport`() {
        val fresh = DefaultKtsSession()
        val path = tempPath("nullable")
        assertTrue(fresh.executeScript("val nothing: String? = null", path).errors.isEmpty())

        assertTrue("nothing" in fresh.complete(""), "the nullable val itself is a candidate")
        assertTrue(fresh.complete("nothing").isEmpty(), "a null value answers no members, not even isNullOrEmpty")
    }

    @Test
    fun `gapNoGenericExtensionMatching`() {
        val members = session.complete("xs")

        assertTrue("size" in members, "the member table itself must still work: $members")
        assertFalse(members.any { it in setOf("sum", "flatten") }, "generic extensions need the element type: $members")
        assertTrue(session.complete("listOf(listOf(1))").isEmpty(), "a call expression is not a receiver")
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
    fun `resolving a member never calls a plain zero-argument method`() {
        val fresh = DefaultKtsSession()
        val path = tempPath("getter-only")
        val marker = "ktsidle.namespace.probe"
        System.clearProperty(marker)
        try {
            val source = "class Probe { fun act(): Int { System.setProperty(\"$marker\", \"yes\"); return 7 };" +
                " val label: String get() = \"ok\" }"
            assertTrue(fresh.executeScript(source, path).errors.isEmpty())
            assertTrue(fresh.executeScript("val probe = Probe()", path).errors.isEmpty())

            assertTrue(fresh.complete("probe.act").isEmpty(), "a bare zero-argument method is not a property")
            assertNull(System.getProperty(marker), "completion executed user code")

            assertTrue(fresh.complete("probe.label").isNotEmpty(), "a real getter property must still resolve")
            assertNull(System.getProperty(marker), "reading a property must not run act()")
            assertTrue("label" in fresh.complete("probe"), "the property must be offered: ${fresh.complete("probe")}")
        } finally {
            System.clearProperty(marker)
        }
    }

    @Test
    fun `a property is not callable`() {
        assertNull(session.callTip("greeting"))
    }

    // ---- ADR-0066: null shadows and null fields stop lookup ----------------

    @Test
    fun `a newer null val shadows an earlier val with the same name`() {
        val fresh = DefaultKtsSession()
        val path = tempPath("shadow-null")
        assertTrue(fresh.executeScript("val shadowed = listOf(1, 2, 3)", path).errors.isEmpty())
        assertTrue(fresh.executeScript("val shadowed: String? = null", path).errors.isEmpty())

        assertEquals("true", fresh.evaluate("shadowed == null").value)
        assertTrue("shadowed" in fresh.complete(""), "the name itself is still declared")
        assertTrue(fresh.complete("shadowed").isEmpty(), "the null shadow must not resolve the old list")
        assertTrue(fresh.complete("shadowed.size").isEmpty(), "nor members through the old list")
    }

    @Test
    fun `a null field does not fall through to a same-named getter`() {
        val fresh = DefaultKtsSession()
        val path = tempPath("null-field")
        val source = """
            class NullField {
                @JvmField val label: String? = null
                fun getLabel(): String = "getter"
            }
        """.trimIndent()
        assertTrue(fresh.executeScript(source, path).errors.isEmpty())
        assertTrue(fresh.executeScript("val nullField = NullField()", path).errors.isEmpty())

        assertTrue(fresh.complete("nullField.label").isEmpty(), "a null field must not resolve through a getter")
        assertTrue("label" in fresh.complete("nullField"), "the field is still a member name")
    }
}
