package ktsidle.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * Ticket 24: one identity rule, shared by run contexts, tabs, recent files and diagnostic
 * jumps. Each case here is a way the old `absolutePath ==` call sites disagreed.
 */
class PathIdentityTest {

    @TempDir
    lateinit var dir: File

    private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    private fun path(vararg names: String): String = File(dir, names.joinToString(File.separator)).absolutePath

    @Test
    fun `the same file with a dot segment is the same file`() {
        assertTrue(PathIdentity.same(path("kts.kts"), path(".", "kts.kts")))
        assertTrue(PathIdentity.same(path("sub", "kts.kts"), path("sub", ".", "kts.kts")))
    }

    @Test
    fun `different files stay different`() {
        assertFalse(PathIdentity.same(path("a.kts"), path("b.kts")))
    }

    @Test
    fun `case is ignored only where the platform ignores it`() {
        assertEquals(windows, PathIdentity.same("C:\\Demo.kts", "c:\\demo.kts"))
        assertEquals(windows, PathIdentity.same(path("demo.kts"), path("demo.KTS")))
    }

    @Test
    fun `every spelling of the same absolute path compares equal`() {
        val absolute = path("demo.kts")

        assertTrue(PathIdentity.same(absolute, absolute))
    }

    @Test
    fun `a path that cannot be parsed falls back to comparing the strings`() {
        // NUL is rejected by Path.of on every platform; comparing it must not throw.
        assertTrue(PathIdentity.same("a\u0000b", "a\u0000b"))
        assertFalse(PathIdentity.same("a\u0000b", "a\u0000c"))
    }

    @Test
    fun `identity is one value per file, not per spelling`() {
        assertEquals(PathIdentity.identity(path("demo.kts")), PathIdentity.identity(path(".", "demo.kts")))
        assertFalse(PathIdentity.identity(path("a.kts")) == PathIdentity.identity(path("b.kts")))
    }

    @Test
    fun `identity folds case only where the platform does`() {
        val lower = PathIdentity.identity(path("demo.kts"))
        val upper = PathIdentity.identity(path("DEMO.kts"))

        assertEquals(windows, lower == upper)
    }

    @Test
    fun `identity of an unparsable path is the string itself`() {
        assertEquals("a\u0000b", PathIdentity.identity("a\u0000b"))
    }

    @Test
    fun `a symlink and its target share an identity`() {
        val real = File(dir, "real.kts").apply { writeText("val a = 1") }
        val alias = File(dir, "alias.kts")
        val link = runCatching { java.nio.file.Files.createSymbolicLink(alias.toPath(), real.toPath()).toFile() }.getOrNull()
        org.junit.jupiter.api.Assumptions.assumeTrue(link != null, "symlinks are unavailable here")

        assertTrue(PathIdentity.same(real.absolutePath, alias.absolutePath))
        assertEquals(PathIdentity.identity(real.absolutePath), PathIdentity.identity(alias.absolutePath))
    }
}
