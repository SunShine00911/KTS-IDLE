package ktsidle.app

import ktsidle.core.PathIdentity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * ADR-0037: the standard input belongs to the document, exactly like its argument line.
 *
 * The rules are shared with [RunArguments] through [PerDocumentText]; what is specific here
 * is the separate key space — input and arguments must never overwrite each other — and the
 * fact that newlines are content, not separators.
 */
class StandardInputTest {

    @TempDir
    lateinit var dir: File

    private val settings = MemorySettings()
    private val input = StandardInput(settings)

    private fun file(name: String): File = File(dir, name).apply { writeText("val v = 1") }

    /** Value keys only: both stores keep their own order key, and neither is a document slot. */
    private fun storedKeys(): Set<String> = settings.keys()
        .filterNot { it == ORDER || it == ARGS_ORDER }
        .toSet()

    @Test
    fun `each document keeps its own input`() {
        val a = file("a.kts")
        val b = file("b.kts")

        input.remember(a, "3\n1 2 3\n")
        input.remember(b, "4\n4 3 2 1\n")

        assertEquals("3\n1 2 3\n", input.of(a))
        assertEquals("4\n4 3 2 1\n", input.of(b))
    }

    @Test
    fun `the key is a hash under its own prefix`() {
        input.remember(file("hash.kts"), "1\n")

        val key = storedKeys().single()
        assertTrue(
            Regex("run/stdin/[0-9a-f]{32}").matches(key),
            "'$key' is not the derived key ADR-0037 specifies"
        )
    }

    /** The two stores share a document but not a slot: writing one must not read back as the other. */
    @Test
    fun `input and arguments do not overwrite each other`() {
        val shared = file("shared.kts")
        val arguments = RunArguments(settings)

        input.remember(shared, "7\n")
        arguments.remember(shared, "--verbose")

        assertEquals("7\n", input.of(shared))
        assertEquals("--verbose", arguments.of(shared))
        assertEquals(2, storedKeys().size, "one document needs one key per store")
    }

    @Test
    fun `clearing the input removes the key and frees the slot`() {
        val target = file("clear.kts")
        input.remember(target, "1\n")
        val key = storedKeys().single()

        input.remember(target, "")

        assertEquals("", input.of(target))
        assertFalse(settings.keys().contains(key))
        assertFalse(settings.get(ORDER).orEmpty().contains(PathIdentity.identity(target.absolutePath)))
    }

    @Test
    fun `an untitled document remembers nothing`() {
        assertEquals("", input.of(null))

        input.remember(null, "1\n")

        assertTrue(settings.keys().isEmpty(), "a document with no path has no key to write")
    }

    @Test
    fun `the eleventh document evicts the first key`() {
        val files = (1..11).map { file("f$it.kts") }

        files.forEach { input.remember(it, "line-$it\n") }

        assertEquals("", input.of(files.first()), "the oldest document's input should be gone")
        assertEquals("line-${files.last()}\n", input.of(files.last()))
        assertEquals(10, storedKeys().size)
    }

    /** Newlines are the payload; the order key is the only place a separator is structural. */
    @Test
    fun `multi-line input survives a round trip`() {
        val target = file("multi.kts")
        val text = "3\n中文 😀\n1 2 3\n"

        input.remember(target, text)

        assertEquals(text, input.of(target))
    }

    private companion object {
        const val ORDER = "run/stdin/order"
        const val ARGS_ORDER = "run/args/order"
    }
}
