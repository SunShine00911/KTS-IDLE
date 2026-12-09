package ktsidle.app

import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Ticket 01's sibling: what Shift+F1 opens for the word under the caret (IDLE's
 * `python_context_help`, which asks pydoc).
 *
 * Kotlin has no pydoc: a script's symbols do not exist as objects until the code runs, so
 * there is nothing to reflect over. What is left is the documentation site, and it has no
 * addressable search page — `kotlinlang.org/docs/search.html` answers 404, and the search box
 * there is client-side JavaScript with no URL contract to build.
 *
 * So this is a site-restricted web search, which is the honest version of "look this word up
 * in the Kotlin documentation". The menu label says 查阅 rather than 文档, because what opens is
 * a search result page, not a definition.
 */
internal object ContextHelp {

    private const val PREFIX = "https://www.bing.com/search?q=site%3Akotlinlang.org+"

    /** The address for [word]; everything goes through the encoder so a dotted name survives. */
    fun uri(word: String): URI =
        URI.create(PREFIX + URLEncoder.encode(word, StandardCharsets.UTF_8).replace("+", "%20"))
}
