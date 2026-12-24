package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ADR-0063 决定 1：控制台文本是不可信输出，「文本 → 位置」的解析任何输入都不许抛异常。
 */
class LocationTextTest {

    @Test
    fun `a file and line is a jump target`() {
        assertEquals(JumpTarget("demo.kts", 12, null), LocationText.find("failed at demo.kts:12"))
    }

    @Test
    fun `a file, line and column carries the column`() {
        assertEquals(JumpTarget("demo.kts", 12, 5), LocationText.find("demo.kts:12:5"))
    }

    @Test
    fun `the largest Int is still a line number`() {
        assertEquals(Int.MAX_VALUE, LocationText.find("demo.kts:2147483647")?.line)
    }

    @Test
    fun `a line number past Int is rejected instead of throwing`() {
        assertNull(LocationText.find("demo.kts:2147483648"))
    }

    @Test
    fun `a fourteen digit line or column is rejected`() {
        assertNull(LocationText.find("demo.kts:99999999999999"))
        assertNull(LocationText.find("demo.kts:1:99999999999999"))
    }

    @Test
    fun `line and column below one are not locations`() {
        assertNull(LocationText.find("demo.kts:0"))
        assertNull(LocationText.find("demo.kts:1:0"))
    }

    @Test
    fun `an overflowing candidate does not hide a later valid one`() {
        assertEquals(
            JumpTarget("demo.kts", 12, null),
            LocationText.find("demo.kts:99999999999999 then demo.kts:12")
        )
    }

    @Test
    fun `a very long token without whitespace does not stall the parse`() {
        val text = "A".repeat(100_000)
        val started = System.nanoTime()

        assertNull(LocationText.find(text))

        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertTrue(elapsedMs < 2_000, "parsing a 100k-character token took $elapsedMs ms")
    }

    @Test
    fun `a location after a very long token is still found`() {
        assertEquals(
            JumpTarget("demo.kts", 12, null),
            LocationText.find("A".repeat(100_000) + "\nfailed at demo.kts:12")
        )
    }

    @Test
    fun `the first valid location wins`() {
        assertEquals(
            JumpTarget("a.kts", 3, null),
            LocationText.find("a.kts:3 and b.kts:4:2")
        )
    }
}
