package ktsidle.app

import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Ticket 04: what the console actually says about a failure. */
class DiagnosticTextTest {

    private val boom = ScriptDiagnostic(
        message = "IllegalStateException: kaboom",
        frames = listOf(
            ScriptFrame("Line_0_main", "boom", "Line_0.main.kts", 1, isUserCode = true),
            ScriptFrame("Line_0_main", "<init>", "Line_0.main.kts", 3, isUserCode = true)
        )
    )

    @Test
    fun `a runtime failure leads with its type and indents its frames`() {
        val lines = DiagnosticText.render(boom)

        assertEquals("IllegalStateException: kaboom", lines[0].text)
        assertEquals("  at Line_0_main.boom (Line_0.main.kts:1)", lines[1].text)
        assertEquals("  at Line_0_main.<init> (Line_0.main.kts:3)", lines[2].text)
        assertTrue(lines.drop(1).all { it.isFrame })
    }

    @Test
    fun `only the file line of a user frame is a link`() {
        val frame = DiagnosticText.render(boom)[1]

        assertEquals(3, frame.segments.size)
        assertNull(frame.segments[0].target, "the frame name itself must not be a link")
        assertEquals("Line_0.main.kts:1", frame.segments[1].text)
        assertEquals(JumpTarget(path = null, line = 1, column = null), frame.segments[1].target)
        assertNull(frame.segments[2].target)
    }

    @Test
    fun `a frame carries the document path so a later window can route it`() {
        val lines = DiagnosticText.render(boom.copy(path = "/tmp/demo.kts"))

        assertEquals(JumpTarget("/tmp/demo.kts", 1, null), lines[1].segments[1].target)
    }

    @Test
    fun `library frames are marked and never clickable`() {
        val lines = DiagnosticText.render(
            ScriptDiagnostic(
                "NoSuchElementException: list is empty",
                frames = listOf(
                    ScriptFrame(
                        "org.apache.commons.lang3.StringUtils", "reverse", "StringUtils.java", 12, isUserCode = false
                    )
                )
            )
        )

        assertEquals("  [库] at org.apache.commons.lang3.StringUtils.reverse (StringUtils.java:12)", lines[1].text)
        assertTrue(lines[1].isLibrary)
        assertTrue(lines[1].segments.all { it.target == null })
    }

    @Test
    fun `a compile error keeps its line and column`() {
        val lines = DiagnosticText.render(ScriptDiagnostic("类型不匹配", line = 1, column = 13))

        assertEquals("行 1, 列 13: 类型不匹配", lines[0].text)
        assertFalse(lines[0].isFrame)
    }

    @Test
    fun `a compile error's position is clickable`() {
        val headline = DiagnosticText.render(
            ScriptDiagnostic("类型不匹配", path = "/tmp/demo.kts", line = 3, column = 5)
        )[0]

        assertEquals(JumpTarget("/tmp/demo.kts", 3, 5), headline.segments.first().target)
        assertEquals("行 3, 列 5", headline.segments.first().text)
        assertNull(headline.segments.last().target, "only the position is a link, not the message")
    }

    @Test
    fun `a diagnostic without a position still says it is an error`() {
        assertEquals("错误: 会话历史不匹配", DiagnosticText.render(ScriptDiagnostic("会话历史不匹配"))[0].text)
    }
}
