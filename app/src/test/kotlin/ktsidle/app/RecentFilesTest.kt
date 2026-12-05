package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Ticket 10: the recent list is a small, pure store over [Settings]. */
class RecentFilesTest {

    private val settings = MemorySettings()

    /** Absolute up front, because the store keys on `absolutePath`. */
    private fun file(name: String) = File("build/tmp/recent-scripts/$name").absoluteFile

    @Test
    fun `the newest file comes first and duplicates move up`() {
        val recent = RecentFiles(settings)

        recent.remember(file("a.kts"))
        recent.remember(file("b.kts"))
        recent.remember(file("a.kts"))

        assertEquals(listOf(file("a.kts"), file("b.kts")), recent.list())
    }

    @Test
    fun `the list is capped and drops the oldest`() {
        val recent = RecentFiles(settings)

        (1..12).forEach { recent.remember(file("s$it.kts")) }

        val list = recent.list()
        assertEquals(10, list.size)
        assertEquals("s12.kts", list.first().name)
        assertEquals("s3.kts", list.last().name)
    }

    @Test
    fun `the list survives a new instance`() {
        RecentFiles(settings).remember(file("kept.kts"))

        assertEquals(listOf(file("kept.kts")), RecentFiles(settings).list())
    }

    @Test
    fun `forgetting removes exactly that path`() {
        val recent = RecentFiles(settings)
        recent.remember(file("a.kts"))
        recent.remember(file("b.kts"))

        recent.forget(file("a.kts"))

        assertEquals(listOf(file("b.kts")), recent.list())
    }

    /**
     * Ticket 24: a recent list keyed on raw strings would hold `C:\a.kts` and `c:\a.kts`
     * as two entries, so restoring one would look like a different document to the editor.
     */
    @Test
    fun `the same path in another case is not listed twice`() {
        assumeTrue(
            System.getProperty("os.name").startsWith("Windows", ignoreCase = true),
            "a case-insensitive file system is the subject of this test"
        )
        val recent = RecentFiles(settings)

        recent.remember(file("a.kts"))
        recent.remember(File(file("a.kts").absolutePath.uppercase()))

        assertEquals(1, recent.list().size)
    }

    @Test
    fun `an empty store lists nothing`() {
        assertTrue(RecentFiles(settings).list().isEmpty())
    }
}
