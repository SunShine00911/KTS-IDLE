package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ticket 04. The interesting part is not "a boolean round-trips" but what happens to the three
 * values nobody meant to write: a missing key, an empty string, and a value from some future
 * version. All three must land on the shipped default rather than on "off" — a window that
 * silently loses its line numbers looks like a regression, not like a setting.
 */
class EditorPreferencesTest {

    private val store = MemorySettings()
    private val preferences = EditorPreferences(store)

    @Test
    fun `line numbers are on when nothing was ever stored`() {
        assertTrue(preferences.lineNumbers)
    }

    @Test
    fun `turning them off is remembered`() {
        preferences.lineNumbers = false

        assertFalse(preferences.lineNumbers)
        assertEquals("false", store.get("view/line-numbers"))
    }

    @Test
    fun `turning them back on is remembered too`() {
        preferences.lineNumbers = false
        preferences.lineNumbers = true

        assertTrue(preferences.lineNumbers)
        assertTrue(EditorPreferences(store).lineNumbers, "a fresh instance on the same store forgot")
    }

    @Test
    fun `anything but an explicit false reads as on`() {
        for (written in listOf("", "banana", "1", "TRUE")) {
            val other = MemorySettings(mapOf("view/line-numbers" to written)).let(::EditorPreferences)

            assertTrue(other.lineNumbers, "「$written」should not hide the column")
        }
    }

    @Test
    fun `code context is on by default and can be turned off`() {
        assertTrue(preferences.codeContext)

        preferences.codeContext = false

        assertFalse(preferences.codeContext)
        assertFalse(EditorPreferences(store).codeContext)
    }

    @Test
    fun `an empty update is not an error`() {
        assertTrue(store.get("view/line-numbers") == null)
        assertEquals(true, preferences.lineNumbers)
    }
}
