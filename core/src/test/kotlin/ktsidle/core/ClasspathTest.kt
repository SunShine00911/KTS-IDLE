package ktsidle.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * ADR-0042: the child must not inherit a classpath that only means something relative to
 * the directory the launcher happened to start in.
 */
class ClasspathTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `a wildcard becomes the absolute jar paths it stands for`() {
        val lib = File(dir, "lib").apply { mkdirs() }
        listOf("b.jar", "a.jar", "notes.txt").forEach { File(lib, it).writeText("") }

        val expanded = Classpath.absolutize("${lib.path}${File.separator}*", dir)

        assertEquals(
            listOf(File(lib, "a.jar").absolutePath, File(lib, "b.jar").absolutePath),
            expanded.split(File.pathSeparator)
        )
    }

    @Test
    fun `a relative entry is resolved against the launch directory`() {
        val expanded = Classpath.absolutize("lib/one.jar", dir)

        assertEquals(File(dir, "lib/one.jar").absolutePath, expanded)
    }

    @Test
    fun `entries stay in order and absolute entries are left alone`() {
        val absolute = File(dir, "abs.jar").absolutePath

        val expanded = Classpath.absolutize("$absolute${File.pathSeparator}lib/x.jar", dir)

        assertEquals(
            listOf(absolute, File(dir, "lib/x.jar").absolutePath),
            expanded.split(File.pathSeparator)
        )
    }

    @Test
    fun `a wildcard over a missing directory keeps the original string`() {
        val raw = "${File(dir, "gone").path}${File.separator}*"

        // Nothing to expand means the spawn will fail either way; saying the same path the
        // caller passed makes the error message point at the right directory.
        assertEquals(raw, Classpath.absolutize(raw, dir))
    }
}
