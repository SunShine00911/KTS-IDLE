package ktsidle.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files

/** Ticket 03: @file:DependsOn resolution, cache reuse and failure diagnostics at the :core seam. */
class DependencyResolutionTest {

    /**
     * ADR-0024: the core refuses to run a document with no path — an unsaved document has no
     * `__FILE__`. These tests only need a stable one so every run shares an engine context.
     */
    private val scriptPath = File("build/tmp/ktsidle-test/dependency.kts").absolutePath

    private fun KtsSession.runScript(source: String) = executeScript(source, scriptPath)

    @Tag("network")
    @Test
    fun `valid coordinate lets the script use library types`() {
        val result = DefaultKtsSession().runScript(
            """
            @file:DependsOn("org.apache.commons:commons-lang3:3.14.0")
            import org.apache.commons.lang3.StringUtils
            println(StringUtils.reverse("KTS-IDLE"))
            """.trimIndent()
        )

        assertEquals("ELDI-STK", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "expected no diagnostics, got ${result.errors}")
    }

    @Tag("network")
    @Test
    fun `second execution reuses the cached artifact instead of downloading again`() {
        val coordinate = "org.apache.commons:commons-lang3:3.14.0"
        val source = """
            @file:DependsOn("$coordinate")
            import org.apache.commons.lang3.StringUtils
            println(StringUtils.reverse("IDLE"))
        """.trimIndent()

        val first = DefaultKtsSession().runScript(source)
        assertTrue(first.errors.isEmpty(), "first resolution failed: ${first.errors}")

        val cachedJar = DependencyCache.local().artifact(coordinate)
        assertNotNull(cachedJar, "first resolution should populate the local cache")
        val downloadedAt = Files.getLastModifiedTime(cachedJar)

        val second = DefaultKtsSession().runScript(source)

        assertEquals("ELDI", second.stdout.trim())
        assertTrue(second.errors.isEmpty(), "cached dependency should still resolve, got ${second.errors}")
        assertEquals(
            downloadedAt,
            Files.getLastModifiedTime(cachedJar),
            "second execution must reuse the cached jar instead of downloading it again"
        )
    }

    @Tag("network")
    @Test
    fun `reset keeps cached artifacts on disk`() {
        val coordinate = "org.apache.commons:commons-lang3:3.14.0"
        val session = DefaultKtsSession()
        session.runScript(
            """
            @file:DependsOn("$coordinate")
            import org.apache.commons.lang3.StringUtils
            println(StringUtils.reverse("CACHE"))
            """.trimIndent()
        )
        assertNotNull(DependencyCache.local().artifact(coordinate))

        session.reset()

        assertNotNull(
            DependencyCache.local().artifact(coordinate),
            "Reset must clear in-memory state without deleting the dependency cache"
        )
        val afterReset = DefaultKtsSession().runScript(
            """
            @file:DependsOn("$coordinate")
            import org.apache.commons.lang3.StringUtils
            println(StringUtils.reverse("IDLE"))
            """.trimIndent()
        )
        assertEquals("ELDI", afterReset.stdout.trim())
        assertTrue(afterReset.errors.isEmpty(), "cache should still serve a new session, got ${afterReset.errors}")
    }

    @Test
    fun `malformed coordinate is reported with an actionable diagnostic`() {
        val result = DefaultKtsSession().runScript("""@file:DependsOn("no-colons")""")

        assertTrue(
            result.errors.any { "no-colons" in it.message && "group:artifact:version" in it.message },
            "expected an actionable format diagnostic, got ${result.errors}"
        )
    }

    @Test
    fun `annotation text inside a string literal is not treated as a dependency`() {
        val result = DefaultKtsSession().runScript(
            """println("@file:DependsOn(\"no-colons\")")"""
        )

        assertEquals("@file:DependsOn(\"no-colons\")", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "string literals must not be validated as annotations, got ${result.errors}")
    }

    @Test
    fun `multi-line string literal containing annotation text is not validated`() {
        val result = DefaultKtsSession().runScript(
            """
            val text = ""${'"'}
            @file:DependsOn("no-colons")
            ""${'"'}
            print(text.trim())
            """.trimIndent()
        )

        assertEquals("@file:DependsOn(\"no-colons\")", result.stdout.trim())
        assertTrue(result.errors.isEmpty(), "a multi-line literal is not a file header, got ${result.errors}")
    }

    @Test
    fun `coordinates containing path separators are rejected`() {
        val traversal = "../../tmp:passwd:1"

        assertNull(DependencyCache.local().artifact(traversal), "cache lookup must not escape its root")

        val result = DefaultKtsSession().runScript("""@file:DependsOn("$traversal")""")
        assertTrue(
            result.errors.any { "group:artifact:version" in it.message },
            "path separators must be rejected as a malformed coordinate, got ${result.errors}"
        )
    }

    @Test
    fun `coordinates with extra segments are rejected consistently`() {
        val classifierCoordinate = "org.apache.commons:commons-lang3:3.14.0:classifier"

        assertNull(
            DependencyCache.local().artifact(classifierCoordinate),
            "cache lookup must not silently drop a classifier segment"
        )

        val result = DefaultKtsSession().runScript("""@file:DependsOn("$classifierCoordinate")""")
        assertTrue(
            result.errors.any { "group:artifact:version" in it.message },
            "v1 only accepts group:artifact:version, got ${result.errors}"
        )
    }

    @Test
    fun `unresolvable coordinate in an unreachable repository is reported without crashing`() {
        val result = DefaultKtsSession().runScript(
            """
            @file:Repository("file:///D:/kts-idle-missing-repo")
            @file:DependsOn("org.apache.commons:commons-math3:999.0.0")
            println("after")
            """.trimIndent()
        )

        assertEquals("", result.stdout.trim(), "script must not run when a dependency cannot resolve")
        assertTrue(
            result.errors.any { "commons-math3" in it.message && "解析失败" in it.message },
            "expected a resolution failure naming the coordinate, got ${result.errors}"
        )
    }
}
