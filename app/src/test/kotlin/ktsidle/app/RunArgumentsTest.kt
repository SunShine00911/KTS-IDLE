package ktsidle.app

import ktsidle.core.PathIdentity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * ADR-0030: the argument line belongs to the document.
 *
 * These cases are the storage half — which file reads which line, what eviction and
 * clearing do to the keys. The panel half (dialog initial value, Save As migration) is in
 * `KtsIdlePanelTest`.
 */
class RunArgumentsTest {

    @TempDir
    lateinit var dir: File

    private val settings = MemorySettings()
    private val args = RunArguments(settings)

    private val windows = System.getProperty("os.name").startsWith("Windows", ignoreCase = true)

    private fun file(name: String): File = File(dir, name).apply { writeText("val v = 1") }

    private fun storedKeys(): Set<String> = settings.keys().filterTo(mutableSetOf()) { it != ORDER }

    private fun order(): List<String> = settings.get(ORDER).orEmpty().lines().filter { it.isNotBlank() }

    @Test
    fun `an untitled document has no line and remembers nothing`() {
        assertEquals("", args.of(null))

        args.remember(null, "--verbose")

        assertTrue(settings.keys().isEmpty(), "a document with no path has no key to write")
    }

    @Test
    fun `each document keeps its own line`() {
        val a = file("a.kts")
        val b = file("b.kts")

        args.remember(a, "--input a.txt")
        args.remember(b, "--input b.txt")

        assertEquals("--input a.txt", args.of(a))
        assertEquals("--input b.txt", args.of(b))
    }

    @Test
    fun `another spelling of the same file reads the same line`() {
        val target = file("demo.kts")
        args.remember(target, "--x")
        val dotted = File(target.parentFile, "." + File.separator + target.name)

        assertEquals("--x", args.of(dotted), "identity normalises away the dot segment")
        assertEquals(1, storedKeys().size, "two spellings must not create two slots")
    }

    @Test
    fun `case is one slot only on a case-insensitive platform`() {
        val target = file("Demo.kts")
        args.remember(target, "--x")
        val shouty = File(target.parentFile, target.name.uppercase())

        assertEquals(windows, args.of(shouty) == "--x")
    }

    @Test
    fun `the key is a hash, never the path`() {
        args.remember(file("hash.kts"), "--x")

        val key = storedKeys().single()
        assertTrue(
            Regex("run/args/[0-9a-f]{32}").matches(key),
            "'$key' is not the derived key ADR-0030 specifies (paths are not legal Preferences keys)"
        )
    }

    @Test
    fun `the eleventh document evicts the first key`() {
        val files = (1..11).map { file("f$it.kts") }

        files.forEach { args.remember(it, "--v${it.name}") }

        assertEquals("", args.of(files.first()), "the oldest document's line should be gone")
        assertEquals("--v${files.last().name}", args.of(files.last()))
        assertEquals(10, storedKeys().size, "only the ten most recent documents keep a key")
        assertFalse(order().contains(PathIdentity.identity(files.first().absolutePath)))
    }

    @Test
    fun `clearing the line removes the key and frees the slot`() {
        val target = file("clear.kts")
        args.remember(target, "--x")
        val key = storedKeys().single()

        args.remember(target, "")

        assertEquals("", args.of(target))
        assertFalse(settings.keys().contains(key), "an emptied line must not leave a value behind")
        assertFalse(
            order().contains(PathIdentity.identity(target.absolutePath)),
            "an emptied line must not hold one of the ten slots"
        )
    }

    @Test
    fun `the newest document is first in the order`() {
        val a = file("a.kts")
        val b = file("b.kts")

        args.remember(a, "1")
        args.remember(b, "2")
        args.remember(a, "3")

        assertEquals(
            listOf(PathIdentity.identity(a.absolutePath), PathIdentity.identity(b.absolutePath)),
            order(),
            "remembering a document again moves it to the front instead of duplicating it"
        )
    }

    private companion object {
        const val ORDER = "run/args/order"
    }
}
