package ktsidle.app.ui

import ktsidle.app.MemorySettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.awt.Font
import java.io.ByteArrayOutputStream
import java.io.PrintStream

/**
 * Ticket v8-03: the body font's family, as one shared value beside [TextSize].
 *
 * The machine's real font list is injected in every case here: a test that asserted "Courier
 * New is installed" would pass on this laptop and fail in a container.
 */
class TextFaceTest {

    /** What this test pretends is installed; `Serif` is a logical family every JVM can draw. */
    private fun available() = setOf(Font.MONOSPACED, "Serif")

    @Test
    fun `a fresh window opens on the monospaced default`() {
        assertEquals(Font.MONOSPACED, TextFace().family)
    }

    @Test
    fun `setting a face is applied and every listener hears it`() {
        val face = TextFace(available = ::available)
        val heard = mutableListOf<String>()
        face.onChange { heard += it }

        assertEquals("Serif", face.set("Serif"))
        assertEquals("Serif", face.family)
        assertEquals(listOf("Serif"), heard)
    }

    /**
     * A family the machine has lost would otherwise be handed to `Font(...)`, which silently
     * substitutes a proportional face — the one outcome the monospace assumption cannot take.
     */
    @Test
    fun `a family the machine does not have falls back to the default`() {
        val face = TextFace(available = ::available)

        assertEquals(Font.MONOSPACED, face.set("Some Uninstalled Face"))
        assertEquals(Font.MONOSPACED, face.family)
    }

    @Test
    fun `the face is written where the next window will find it`() {
        val settings = MemorySettings()

        TextFace(settings, available = ::available).set("Serif")

        assertEquals("Serif", settings.get(TextFace.KEY))
        assertEquals("Serif", TextFace(settings, available = ::available).family)
    }

    @Test
    fun `a stored family that has since been uninstalled opens on the default`() {
        val stored = MemorySettings(mapOf(TextFace.KEY to "Gone Face"))

        assertEquals(Font.MONOSPACED, TextFace(stored, available = ::available).family)
    }

    @Test
    fun `an unsubscribed listener stops hearing changes`() {
        val face = TextFace(available = ::available)
        var heard = 0
        val stop = face.onChange { heard++ }

        stop()
        face.set("Serif")

        assertEquals(0, heard)
        assertEquals(0, face.listenerCount())
    }

    @Test
    fun `a no-op set does not notify`() {
        val face = TextFace(available = ::available)
        var notified = 0
        face.onChange { notified++ }

        face.set(Font.MONOSPACED)

        assertEquals(0, notified)
    }

    @Test
    fun `one broken listener does not leave the other surfaces behind`() {
        val face = TextFace(available = ::available)
        var heard = 0
        face.onChange { error("this surface cannot change face") }
        face.onChange { heard++ }

        val original = System.err
        System.setErr(PrintStream(ByteArrayOutputStream()))
        try {
            face.set("Serif")
        } finally {
            System.setErr(original)
        }

        assertEquals(1, heard, "a failing listener must not stop the rest")
    }
}
