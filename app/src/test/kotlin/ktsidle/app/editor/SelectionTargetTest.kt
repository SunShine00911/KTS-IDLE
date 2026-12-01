package ktsidle.app.editor

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SelectionTargetTest {

    private val script = "val a = 1\nprintln(a)\n"

    @Test
    fun `sends the selection when there is one`() {
        assertEquals("a = 1", SelectionTarget.textAt(script, 4, 9, 0))
    }

    @Test
    fun `sends the caret line when the selection is empty`() {
        assertEquals("println(a)", SelectionTarget.textAt(script, 12, 12, 12))
    }

    @Test
    fun `caret at the line start still sends that line`() {
        assertEquals("val a = 1", SelectionTarget.textAt(script, 0, 0, 0))
        assertEquals("println(a)", SelectionTarget.textAt(script, 10, 10, 10))
    }

    @Test
    fun `blank line sends nothing`() {
        assertEquals("", SelectionTarget.textAt(script, 21, 21, 21))
    }
}
