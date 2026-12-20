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

        (1..25).forEach { recent.remember(file("s$it.kts")) }

        val list = recent.list()
        assertEquals(21, list.size, "IDLE keeps 21: the length of its ulchars table, not a round number")
        assertEquals("s25.kts", list.first().name)
        assertEquals("s5.kts", list.last().name)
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

    // ---- ticket 40: dead paths do not keep a place --------------------------

    /** Wraps the in-memory store so a test can tell "read it again" from "wrote it back". */
    private class CountingSettings(private val delegate: Settings = MemorySettings()) : Settings by delegate {
        var writes = 0

        override fun put(key: String, value: String) {
            writes++
            delegate.put(key, value)
        }
    }

    @Test
    fun `pruning drops the paths that no longer exist and writes the result back`() {
        val store = CountingSettings()
        val alive = existing("alive.kts")
        val gone = existing("gone.kts")
        RecentFiles(store).remember(alive)
        RecentFiles(store).remember(gone)
        assertTrue(gone.delete(), "the fixture has to be deletable to mean anything")
        store.writes = 0

        val pruned = RecentFiles(store).prune()

        assertEquals(listOf(alive), pruned)
        assertEquals(1, store.writes, "a pruned list has to be persisted, or the slot stays taken")
        assertEquals(listOf(alive), RecentFiles(store).list(), "the store itself forgets")
    }

    @Test
    fun `a path on an unreachable folder stays in the store instead of being pruned`() {
        val store = CountingSettings()
        val alive = existing("alive.kts")
        val away = file("offline/away.kts")
        RecentFiles(store).remember(alive)
        RecentFiles(store).remember(away)
        store.writes = 0

        val pruned = RecentFiles(store).prune()

        assertEquals(listOf(alive), pruned, "an unreachable path is not shown as alive right now")
        assertEquals(0, store.writes, "temporary unreachability must not erase the entry")
        assertTrue(away in RecentFiles(store).list(), "the store forgot a path on an offline share")
    }

    @Test
    fun `pruning an intact list does not touch the store`() {
        val store = CountingSettings()
        RecentFiles(store).remember(existing("here.kts"))
        store.writes = 0

        assertEquals(1, RecentFiles(store).prune().size)
        assertEquals(0, store.writes, "nothing was dead, so nothing should be rewritten")
    }

    /** A path that really is on disk: `prune` is about existence, unlike the ordering cases. */
    private fun existing(name: String): File = file(name).apply {
        parentFile.mkdirs()
        writeText("val a = 1")
    }
}
