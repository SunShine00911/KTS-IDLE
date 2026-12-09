package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ticket 03. The address is the whole feature, so it is asserted literally: a link that lands
 * on the wrong site or drops half a qualified name is worse than no link, because the user
 * believes the search happened.
 */
class ContextHelpTest {

    @Test
    fun `the search is restricted to the Kotlin documentation site`() {
        val uri = ContextHelp.uri("StringBuilder").toString()

        assertTrue(uri.startsWith("https://"), uri)
        assertTrue("site%3Akotlinlang.org" in uri, uri)
        assertTrue(uri.endsWith("+StringBuilder"), uri)
    }

    @Test
    fun `a dotted name survives encoding`() {
        val uri = ContextHelp.uri("StringBuilder.append").toString()

        assertTrue(uri.endsWith("+StringBuilder.append"), uri)
    }

    @Test
    fun `a non-ascii word is percent-encoded, not dropped`() {
        val uri = ContextHelp.uri("列表").toString()

        assertTrue(uri.contains("%E5%88%97%E8%A1%A8"), uri)
        assertEquals(-1, uri.indexOf(' '), "a raw space would cut the query in two")
    }
}
