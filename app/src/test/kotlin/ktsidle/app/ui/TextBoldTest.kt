package ktsidle.app.ui

import ktsidle.app.MemorySettings
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** ADR-0073: one bold switch, shared by every body-text surface and off by default. */
class TextBoldTest {

    @Test
    fun `a fresh window opens plain and works without a store`() {
        val bold = TextBold()

        assertFalse(bold.enabled)
        assertTrue(bold.set(true))
        assertFalse(bold.set(false))
    }

    @Test
    fun `turning bold on stores it under its own key`() {
        val store = MemorySettings()
        val bold = TextBold(store)

        bold.set(true)

        assertEquals("true", store.get(TextBold.KEY))
        assertTrue(TextBold(store).enabled, "a stored bold must come back on the next window")
    }

    @Test
    fun `setting the same value again does not notify`() {
        val bold = TextBold()
        var notified = 0
        bold.onChange { notified++ }

        bold.set(false)

        assertEquals(0, notified)
    }

    @Test
    fun `every surface that listens hears the change and can unsubscribe`() {
        val bold = TextBold()
        val heard = mutableListOf<Boolean>()
        val stop = bold.onChange { heard += it }

        bold.set(true)
        stop()
        bold.set(false)

        assertEquals(listOf(true), heard)
        assertEquals(0, bold.listenerCount())
    }

    @Test
    fun `one broken listener does not leave the other surfaces behind`() {
        val bold = TextBold()
        var heard = 0
        bold.onChange { error("this surface cannot change weight") }
        bold.onChange { heard++ }

        val original = System.err
        System.setErr(PrintStream(ByteArrayOutputStream()))
        try {
            bold.set(true)
        } finally {
            System.setErr(original)
        }

        assertEquals(1, heard, "a failing listener must not stop the rest")
    }
}
