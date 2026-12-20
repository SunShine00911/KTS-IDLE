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
    fun `backslash escapes quotes but not another backslash`() {
        assertEquals(listOf("a\"b"), Arguments.parse("a\\\"b"))
        assertEquals(listOf("a'b"), Arguments.parse("'a\\'b'"))
        // `\\` used to be the only way to write one backslash. It is not any more: the
        // doubled form is kept as typed, because collapsing it would make a UNC path
        // impossible to express.
        assertEquals(listOf("C:\\\\temp"), Arguments.parse("C:\\\\temp"))
    }

    /**
     * The parser's own rule is "never invent a value the user did not type". Treating the
     * backslash before every character as an escape broke that: `C:\temp` arrived as
     * `C:temp`, and `-Dlog=C:\logs\a.log` lost two characters.
     */
    @Test
    fun `a windows path keeps its backslashes`() {
        assertEquals(listOf("C:\\temp"), Arguments.parse("C:\\temp"))
        assertEquals(listOf("-Dlog=C:\\logs\\a.log"), Arguments.parse("-Dlog=C:\\logs\\a.log"))
        assertEquals(listOf("C:\\Program Files\\app"), Arguments.parse("C:\\Program\\ Files\\app"))
    }

    @Test
    fun `a unc path keeps both leading backslashes`() {
        assertEquals(listOf("\\\\server\\share"), Arguments.parse("\\\\server\\share"))
        assertEquals(listOf("\\\\server\\share\\a.txt"), Arguments.parse("\\\\server\\share\\a.txt"))
    }

    @Test
    fun `a backslash before a quote inside quotes still escapes it`() {
        assertEquals(listOf("a\"b"), Arguments.parse("\"a\\\"b\""))
    }

    @Test
    fun `a quoted value can end with a backslash by doubling it before the closing quote`() {
        assertEquals(listOf("C:\\My Docs\\"), Arguments.parse("\"C:\\My Docs\\\\\""))
    }

    @Test
    fun `a backslash before the closing quote escapes the quote rather than the backslash`() {
        assertEquals(listOf("C:\\My Docs\""), Arguments.parse("\"C:\\My Docs\\\""))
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
