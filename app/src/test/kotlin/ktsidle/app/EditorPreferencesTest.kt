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

    // ---- ticket 06: the two settings the dialog added ------------------------

    @Test
    fun `the indent width is four when nothing was ever stored`() {
        assertEquals(4, preferences.indentWidth)
    }

    @Test
    fun `a chosen indent width survives a restart`() {
        preferences.indentWidth = 8

        assertEquals(8, preferences.indentWidth)
        assertEquals(8, EditorPreferences(store).indentWidth, "a fresh instance on the same store forgot")
    }

    /**
     * A stored 3 is what a hand-edited registry or a build that once allowed arbitrary widths
     * would leave behind. Reading it back as 4 is the only safe answer: no rule downstream
     * knows what an odd width means for a file that mixes tabs and spaces (ADR-0045).
     */
    @Test
    fun `a stored width that is not offered reads back as four`() {
        for (written in listOf("3", "0", "-4", "wide", "")) {
            val other = MemorySettings(mapOf("edit/indent-width" to written)).let(::EditorPreferences)

            assertEquals(4, other.indentWidth, "「$written」should not reach the editor")
        }
    }

    @Test
    fun `writing a width that is not offered stores the default instead`() {
        preferences.indentWidth = 3

        assertEquals(4, preferences.indentWidth)
        assertEquals("4", store.get("edit/indent-width"), "the store must not keep a width nobody can use")
    }

    @Test
    fun `trimming on save is on by default and can be turned off`() {
        assertTrue(preferences.trimOnSave)

        preferences.trimOnSave = false

        assertFalse(preferences.trimOnSave)
        assertFalse(EditorPreferences(store).trimOnSave, "the format menu and the dialog share this key")
    }

    @Test
    fun `anything but an explicit false still trims`() {
        for (written in listOf("", "banana", "1")) {
            val other = MemorySettings(mapOf("edit/trim-on-save" to written)).let(::EditorPreferences)

            assertTrue(other.trimOnSave, "「$written」should not start keeping trailing spaces")
        }
    }
}
