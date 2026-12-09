package ktsidle.app

import ktsidle.app.editor.IndentStyle
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ticket 06. The dialog itself cannot be built without a display, so what is tested here is
 * the half that can be wrong in a quiet way: whether the four controls come back out as the
 * four values, and whether the combo's labels mean the widths they claim to.
 */
class SettingsFormTest {

    @Test
    fun `the form opens on the values it was given`() {
        val form = SettingsForm(EditorSettings(fontSize = 18, indentWidth = 8, lineNumbers = false, trimOnSave = false))

        assertEquals(EditorSettings(18, 8, false, false), form.current())
    }

    @Test
    fun `the combo offers exactly the three widths`() {
        val form = SettingsForm(EditorSettings())

        val labels = (0 until form.indentWidthCombo.itemCount).map { form.indentWidthCombo.getItemAt(it) }

        assertEquals(listOf("2 个空格", "4 个空格", "8 个空格"), labels)
    }

    @Test
    fun `each combo row maps back to its width`() {
        val form = SettingsForm(EditorSettings())

        for (index in 0 until form.indentWidthCombo.itemCount) {
            form.indentWidthCombo.selectedIndex = index
            assertEquals(IndentStyle.ALLOWED[index], form.current().indentWidth)
        }
    }

    @Test
    fun `an unusable stored width shows as four rather than an empty box`() {
        val form = SettingsForm(EditorSettings(indentWidth = 3))

        assertEquals(4, form.current().indentWidth)
    }

    @Test
    fun `a font size outside the range is clamped on the way in`() {
        assertEquals(40, SettingsForm(EditorSettings(fontSize = 99)).current().fontSize)
        assertEquals(8, SettingsForm(EditorSettings(fontSize = 1)).current().fontSize)
    }

    @Test
    fun `the checkboxes start where the settings are`() {
        val off = SettingsForm(EditorSettings(lineNumbers = false, trimOnSave = false))
        assertFalse(off.lineNumbersBox.isSelected)
        assertFalse(off.trimOnSaveBox.isSelected)

        val on = SettingsForm(EditorSettings())
        assertTrue(on.lineNumbersBox.isSelected)
        assertTrue(on.trimOnSaveBox.isSelected)
    }
}
