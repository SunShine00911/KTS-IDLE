package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

class ScriptEditorTest {

    @Test
    fun `colouring never enters the undo history`() {
        val editor = ScriptEditor()

        editor.setText("val answer = 42\nprintln(answer)\n")

        assertFalse(editor.canUndo(), "syntax colouring must not create undoable edits")
        assertEquals("val answer = 42\nprintln(answer)\n", editor.text())
    }
}
