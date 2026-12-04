package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Ticket 08: the splitter is a pure function, so every rule is asserted directly. */
class ArgumentsTest {

    @Test
    fun `blank input produces no arguments`() {
        assertEquals(emptyList<String>(), Arguments.parse(""))
        assertEquals(emptyList<String>(), Arguments.parse("   \t "))
    }

    @Test
    fun `whitespace separates and collapses`() {
        assertEquals(listOf("a", "b", "c"), Arguments.parse("a b   c"))
        assertEquals(listOf("a", "b"), Arguments.parse("  a\tb  "))
    }

    @Test
    fun `double quotes protect spaces`() {
        assertEquals(listOf("a b"), Arguments.parse("\"a b\""))
        assertEquals(listOf("a b", "c"), Arguments.parse("\"a b\" c"))
    }

    @Test
    fun `single quotes protect spaces too`() {
        assertEquals(listOf("a b"), Arguments.parse("'a b'"))
    }

    @Test
    fun `quotes can start in the middle of an argument`() {
        assertEquals(listOf("prefix a b suffix"), Arguments.parse("prefix\" a b \"suffix"))
    }

    @Test
    fun `an empty quoted string is a real empty argument`() {
        assertEquals(listOf(""), Arguments.parse("\"\""))
        assertEquals(listOf("a", "", "b"), Arguments.parse("a \"\" b"))
    }

    @Test
    fun `an unterminated quote is closed instead of rejected`() {
        assertEquals(listOf("unterminated"), Arguments.parse("\"unterminated"))
        assertEquals(listOf("a b"), Arguments.parse("'a b"))
    }

    @Test
    fun `backslash escapes a space and keeps the text together`() {
        assertEquals(listOf("a b"), Arguments.parse("a\\ b"))
    }

    @Test
    fun `backslash escapes quotes and itself`() {
        assertEquals(listOf("a\"b"), Arguments.parse("a\\\"b"))
        assertEquals(listOf("a'b"), Arguments.parse("'a\\'b'"))
        assertEquals(listOf("C:\\temp"), Arguments.parse("C:\\\\temp"))
    }

    @Test
    fun `a dangling backslash is kept rather than dropped`() {
        assertEquals(listOf("a\\"), Arguments.parse("a\\"))
    }

    @Test
    fun `quoted text is not re-split on the way out`() {
        assertEquals(
            listOf("--flag", "two words", "plain"),
            Arguments.parse("--flag \"two words\" plain")
        )
    }
}
