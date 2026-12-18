package ktsidle.app.ui

import ktsidle.app.MemorySettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.PrintStream

/** ADR-0043: one size, shared by every text surface, clamped and remembered. */
class TextSizeTest {

    @Test
    fun `a fresh window opens at the default with the console one point under it`() {
        val size = TextSize()

        assertEquals(TextSize.DEFAULT, size.size)
        assertEquals(TextSize.DEFAULT - 1, size.secondary)
    }

    @Test
    fun `a step is applied and reported`() {
        val size = TextSize()

        assertEquals(TextSize.DEFAULT + 1, size.adjust(1))
        assertEquals(TextSize.DEFAULT + 1, size.size)
    }

    @Test
    fun `the size is clamped to a readable range`() {
        val size = TextSize()

        assertEquals(TextSize.MAX, size.adjust(999))
        assertEquals(TextSize.MAX, size.adjust(1), "a clamp must not report a size it did not apply")
        assertEquals(TextSize.MIN, size.adjust(-999))
    }

    @Test
    fun `reset returns to the default`() {
        val size = TextSize()
        size.adjust(5)

        assertEquals(TextSize.DEFAULT, size.reset())
        assertEquals(TextSize.DEFAULT, size.size)
    }

    @Test
    fun `every surface that listens hears the new size`() {
        val size = TextSize()
        val heard = mutableListOf<Int>()
        size.onChange { heard += it }

        size.adjust(2)
        size.adjust(2)

        assertEquals(listOf(TextSize.DEFAULT + 2, TextSize.DEFAULT + 4), heard)
    }

    @Test
    fun `an unsubscribed listener stops hearing changes`() {
        val size = TextSize()
        var heard = 0
        val stop = size.onChange { heard++ }

        stop()
        size.adjust(2)

        assertEquals(0, heard)
        assertEquals(0, size.listenerCount())
    }

    @Test
    fun `a clamped no-op does not notify`() {
        val size = TextSize(initial = TextSize.MAX)
        var notified = 0
        size.onChange { notified++ }

        size.adjust(1)

        assertEquals(0, notified)
    }

    @Test
    fun `the size is written where the next window will find it`() {
        val settings = MemorySettings()

        TextSize(settings).adjust(3)

        assertEquals((TextSize.DEFAULT + 3).toString(), settings.get(TextSize.KEY))
        assertEquals(TextSize.DEFAULT + 3, TextSize(settings).size)
    }

    @Test
    fun `a stored value outside the range is clamped on the way in`() {
        assertEquals(TextSize.MAX, TextSize(MemorySettings(mapOf(TextSize.KEY to "400"))).size)
    }

    @Test
    fun `a stored value that is not a number falls back to the default`() {
        assertEquals(TextSize.DEFAULT, TextSize(MemorySettings(mapOf(TextSize.KEY to "big"))).size)
    }

    @Test
    fun `one broken listener does not leave the other surfaces behind`() {
        val size = TextSize()
        var heard = 0
        size.onChange { error("this surface cannot resize") }
        size.onChange { heard++ }

        val original = System.err
        System.setErr(PrintStream(ByteArrayOutputStream()))
        try {
            size.adjust(1)
        } finally {
            System.setErr(original)
        }

        assertEquals(1, heard, "a failing listener must not stop the rest")
    }
}
