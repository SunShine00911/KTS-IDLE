package ktsidle.core.protocol

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** ADR-0042: an oversized run is truncated and labelled, not turned into a dead session. */
class CaptureTest {

    @Test
    fun `text under the limit is returned unchanged`() {
        assertEquals("hello\n", Capture.limit("hello\n", 1 shl 10))
    }

    @Test
    fun `an oversized stream keeps its tail and says how much it dropped`() {
        val text = "a".repeat(100) + "TAIL"

        val limited = Capture.limit(text, 16)

        assertTrue(limited.startsWith("……"), limited)
        assertTrue(limited.contains("已省略开头"), limited)
        assertTrue(limited.endsWith("aaaaaaaaaaaaTAIL"), "the tail is what a reader needs: $limited")
    }

    @Test
    fun `a surrogate pair is never cut in half`() {
        // Four bytes per emoji: slicing by chars at a 8-byte budget would leave half a pair.
        val limited = Capture.limit("😀😀😀", 8)

        assertEquals("😀😀", limited.substringAfterLast("……\n"))
    }
}
