package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * Ticket 01. The search is a pure walk over files, so it is tested without opening the dialog —
 * the dialog only has to hand over four values and render what comes back.
 *
 * The cases that matter are the ones where a naive implementation returns "no matches" for a
 * reason the user cannot see: a non-UTF-8 file, a pattern that hid half the directory, a hit
 * cap, and a cancel.
 */
class SearchInFilesTest {

    @TempDir
    lateinit var dir: File

    private fun write(name: String, text: String): File =
        File(dir, name).apply {
            parentFile.mkdirs()
            writeText(text)
        }

    private fun search(
        query: String,
        glob: String = "*.kts",
        caseSensitive: Boolean = true,
        wholeWord: Boolean = false,
        regex: Boolean = false,
        recurse: Boolean = true,
        limit: Int = SearchInFiles.DEFAULT_LIMIT,
        cancel: () -> Boolean = { false }
    ): SearchOutcome =
        SearchInFiles(limit).run(dir, glob, query, caseSensitive, wholeWord, regex, recurse, cancel)

    @Test
    fun `reports one hit per matching line with its line and column`() {
        write("a.kts", "val one = 1\nprintln(\"one\")\nval three = 3")

        val outcome = search("one")

        assertEquals(listOf(1 to 5, 2 to 10), outcome.hits.map { it.line to it.column })
        assertEquals(1, outcome.scannedFiles)
    }

    @Test
    fun `a line with two occurrences is one hit, at the first one`() {
        write("a.kts", "one(one)")

        val outcome = search("one")

        assertEquals(1, outcome.hits.size)
        assertEquals(1, outcome.hits.single().column)
    }

    @Test
    fun `case sensitivity is honored both ways`() {
        write("a.kts", "Foo\nfoo")

        assertEquals(listOf(2), search("foo", caseSensitive = true).hits.map { it.line })
        assertEquals(listOf(1, 2), search("foo", caseSensitive = false).hits.map { it.line })
    }

    @Test
    fun `whole word does not match inside a longer identifier`() {
        write("a.kts", "fooBar()\nfoo()\nmy_foo")

        val outcome = search("foo", wholeWord = true)

        assertEquals(listOf(2), outcome.hits.map { it.line }, outcome.hits.toString())
    }

    @Test
    fun `whole word uses the same identifier alphabet in both modes`() {
        write("a.kts", "变量 = 1\ncafé = 2\nfoo$ foo\n")

        assertEquals(listOf(1), search("变量", wholeWord = true).hits.map { it.line })
        assertEquals(listOf(1), search("变量", wholeWord = true, regex = true).hits.map { it.line })
        assertEquals(listOf(2), search("café", wholeWord = true).hits.map { it.line })
        assertEquals(listOf(2), search("café", wholeWord = true, regex = true).hits.map { it.line })
        assertEquals(listOf(3), search("foo", wholeWord = true).hits.map { it.line })
        assertEquals(listOf(3), search("foo", wholeWord = true, regex = true).hits.map { it.line })
    }

    @Test
    fun `the glob decides which files are opened at all`() {
        write("a.kts", "needle")
        write("b.kt", "needle")
        write("c.txt", "needle")

        assertEquals(listOf("a.kts"), search("needle").hits.map { it.file.name })
        assertEquals(listOf("b.kt"), search("needle", glob = "*.kt").hits.map { it.file.name })
    }

    @Test
    fun `subdirectories are searched`() {
        write("lib/deep/a.kts", "needle")

        assertEquals(listOf("a.kts"), search("needle").hits.map { it.file.name })
    }

    /**
     * Ticket v8-02: the walk obeys the box. Unchecked means the chosen directory only — a file
     * two levels down must not even be opened, which is why the scan count is asserted and not
     * just the absence of hits.
     */
    @Test
    fun `without the recurse box only the chosen directory is read`() {
        write("top.kts", "needle")
        write("lib/deep/a.kts", "needle")

        val outcome = search("needle", recurse = false)

        assertEquals(listOf("top.kts"), outcome.hits.map { it.file.name })
        assertEquals(1, outcome.scannedFiles, "a file below the chosen directory must not be read")
    }

    @Test
    fun `with the recurse box both levels are read and the order is still by path`() {
        write("top.kts", "needle")
        write("lib/deep/a.kts", "needle")

        val outcome = search("needle", recurse = true)

        assertEquals(listOf("a.kts", "top.kts"), outcome.hits.map { it.file.name })
        assertEquals(2, outcome.scannedFiles)
    }

    @Test
    fun `a hidden subdirectory stays out with the box either way`() {
        write(".git/hooks/a.kts", "needle")

        assertTrue(search("needle", recurse = false).hits.isEmpty())
        assertTrue(search("needle", recurse = true).hits.isEmpty())
    }

    @Test
    fun `hidden directories are skipped, but an explicitly chosen hidden root is not`() {
        write(".git/hooks/a.kts", "needle")

        assertTrue(search("needle").hits.isEmpty())

        val outcome = SearchInFiles().run(File(dir, ".git"), "*.kts", "needle", true, false)
        assertEquals(1, outcome.hits.size, "the root the user pointed at must be searched")
    }

    @Test
    fun `a file the editor would refuse is skipped and counted`() {
        write("good.kts", "needle")
        // GBK bytes for 中文: valid as UTF-8 by structure, invalid as a sequence.
        File(dir, "legacy.kts").writeBytes(byteArrayOf(0xD6u.toByte(), 0xD0u.toByte(), 0xCEu.toByte(), 0xC4u.toByte()))

        val outcome = search("needle")

        assertEquals(1, outcome.hits.size)
        assertEquals(1, outcome.skippedFiles)
    }

    @Test
    fun `a directory that vanished before listing is counted as skipped`() {
        val vanished = File(dir, "vanished").apply { mkdirs() }
        write("good.kts", "needle")
        vanished.deleteRecursively()

        val outcome = SearchInFiles().run(vanished, "*.kts", "needle", true, false, recurse = false)

        assertTrue(outcome.hits.isEmpty())
        assertEquals(1, outcome.skippedFiles, "a directory that could not be listed must not read as empty")
    }

    @Test
    fun `hits stop at the limit and say so`() {
        write("a.kts", (1..5).joinToString("\n") { "needle $it" })

        val outcome = search("needle", limit = 2)

        assertEquals(2, outcome.hits.size)
        assertTrue(outcome.truncated)
    }

    @Test
    fun `cancel stops the walk before the next file`() {
        write("a.kts", "needle")
        write("b.kts", "needle")
        var asked = 0

        val outcome = search("needle") { asked++; asked > 1 }

        assertTrue(outcome.cancelled)
        assertEquals(1, outcome.hits.size, "the file already read is not thrown away")
    }

    @Test
    fun `an empty query searches nothing`() {
        write("a.kts", "needle")

        val outcome = search("   ")

        assertTrue(outcome.hits.isEmpty())
        assertEquals(0, outcome.scannedFiles)
        assertFalse(outcome.truncated)
    }

    @Test
    fun `previews are trimmed and cut, but the column is not`() {
        write("a.kts", "        " + "x".repeat(300) + "needle")

        val hit = search("needle").hits.single()

        assertTrue(hit.preview.length <= SearchInFiles.PREVIEW_CHARS, "${hit.preview.length}")
        assertTrue(hit.preview.endsWith("…"))
        assertTrue(!hit.preview.startsWith(" "), "the preview kept the indentation")
        assertEquals(309, hit.column)
    }

    @Test
    fun `results are ordered by path then line`() {
        write("b.kts", "needle\nneedle")
        write("a.kts", "needle")

        val outcome = search("needle")

        assertEquals(
            listOf("a.kts" to 1, "b.kts" to 1, "b.kts" to 2),
            outcome.hits.map { it.file.name to it.line }
        )
    }

    @Test
    fun `the directory and pattern are remembered across instances`() {
        val store = MemorySettings()
        val first = SearchPreferences(store)
        first.directory = dir
        first.glob = "*.kt"

        val second = SearchPreferences(store)

        assertEquals(dir.absolutePath, second.directory?.absolutePath)
        assertEquals("*.kt", second.glob)
    }

    @Test
    fun `an empty pattern falls back to the shipped default`() {
        val preferences = SearchPreferences(MemorySettings())

        preferences.glob = "   "

        assertEquals("*.kts", preferences.glob)
    }

    /**
     * Ticket v8-02: the box starts off (IDLE's `recvar` is never assigned) and an explicit
     * tick is what the next window has to come back with.
     */
    @Test
    fun `the recurse box starts off and a tick is remembered`() {
        val store = MemorySettings()

        assertFalse(SearchPreferences(store).recurse, "an untouched window must search the one directory")

        SearchPreferences(store).recurse = true

        assertTrue(SearchPreferences(store).recurse, "the box has to come back the way it was left")
    }

    @Test
    fun `a pattern query matches by pattern when the box is checked`() {
        write("a.kts", "val one = 1\nval two = 2\n")

        val outcome = search("val \\w+ = \\d", regex = true)

        assertEquals(listOf(1, 2), outcome.hits.map { it.line }, "literal matching would find nothing here")
    }

    /** A pattern in progress is the normal state of that field, so it cannot throw. */
    @Test
    fun `a broken pattern is reported instead of read as a file walk`() {
        write("a.kts", "anything\n")

        val outcome = search("(", regex = true)

        assertTrue(outcome.hits.isEmpty())
        assertTrue(outcome.error!!.contains("@1"), outcome.error)
        assertEquals(0, outcome.scannedFiles, "nothing should be read when the pattern does not compile")
    }

    @Test
    fun `a broken glob is reported instead of taking the worker down`() {
        write("a.kts", "needle\n")

        val outcome = search("needle", glob = "[")

        assertTrue(outcome.hits.isEmpty())
        assertNotNull(outcome.error, "a malformed glob must come back as a reported error")
        assertEquals(0, outcome.scannedFiles)
    }

    @Test
    fun `an empty glob is refused rather than matching every file`() {
        write("a.kts", "needle\n")
        write("b.txt", "needle\n")

        val outcome = search("needle", glob = "   ")

        assertTrue(outcome.hits.isEmpty())
        assertNotNull(outcome.error)
        assertEquals(0, outcome.scannedFiles)
    }

    @Test
    fun `cancel is noticed inside one large file, not just between files`() {
        write("big.kts", (1..2_000).joinToString("") { "needle $it\n" })
        var polls = 0

        val outcome = search("needle") { polls++; polls > 1 }

        assertTrue(outcome.cancelled)
        assertTrue(outcome.hits.size < 2_000, "the rest of the file should not have been scanned")
    }

    @Test
    fun `without the box a bracket is just a bracket`() {
        write("a.kts", "print(\"x\")\n")

        assertEquals(1, search("(").hits.size)
    }

    @Test
    fun `hits stopped at the limit are all delivered to the batch consumer`() {
        write("many.kts", (1..12).joinToString("") { "needle $it\n" })
        val delivered = mutableListOf<FileHit>()

        val outcome = SearchInFiles(limit = 5).run(
            dir, "*.kts", "needle", caseSensitive = true, wholeWord = false,
            onBatch = { delivered += it }
        )

        assertEquals(5, outcome.hits.size)
        assertTrue(outcome.truncated)
        assertEquals(outcome.hits, delivered, "the truncated final batch must reach the list too")
    }

    @Test
    fun `a catastrophic regex fails only its line's file and the walk continues`() {
        // The trailing `!` makes the anchored pattern fail after exploring every split, which
        // is what turns `(a+)+` into a catastrophic backtracking case.
        write("bomb.kts", "a".repeat(40_000) + "!\n")
        write("ok.kts", "aa\n")
        val started = System.nanoTime()

        val outcome = SearchInFiles(limit = 100, matchBudgetMs = 100).run(
            dir, "*.kts", "(a+)+$", caseSensitive = true, wholeWord = false, regex = true
        )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertTrue(elapsedMs < 5_000, "the backtracking line took $elapsedMs ms")
        assertEquals(1, outcome.skippedFiles, "the timed-out file must be counted as skipped")
        assertEquals(listOf("ok.kts"), outcome.hits.map { it.file.name })
        assertFalse(outcome.cancelled, "a budget timeout is not a user cancel")
        assertTrue(outcome.error == null, "a per-file failure is counted, not reported as a pattern error")
    }

    @Test
    fun `cancel stops a catastrophic regex inside one line`() {
        write("bomb.kts", "a".repeat(40_000) + "!\n")
        var polls = 0
        val started = System.nanoTime()

        val outcome = SearchInFiles(matchBudgetMs = 5_000).run(
            dir, "*.kts", "(a+)+$", caseSensitive = true, wholeWord = false, regex = true,
            cancel = { polls++; polls > 2 }
        )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        assertTrue(outcome.cancelled)
        assertTrue(elapsedMs < 2_000, "cancel took $elapsedMs ms to interrupt the line")
        assertTrue(polls > 2, "the cancel callback was never sampled inside the match")
    }
}
