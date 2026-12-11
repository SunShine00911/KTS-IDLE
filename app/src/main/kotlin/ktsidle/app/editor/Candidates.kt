package ktsidle.app.editor

/**
 * Candidate merging for the completion popup (ticket v6-02).
 *
 * The server only knows names; everything language-shaped happens here. Prefix filtering,
 * case folding, deduplication and the size cap are one pure function so the popup never
 * grows a second opinion about what it is showing.
 *
 * The cap is a reading limit, not a protocol limit: the core already refuses to send more
 * than 500 names, and a list longer than [LIMIT] cannot be scanned by eye anyway.
 */
object Candidates {

    const val LIMIT = 100

    /**
     * [names] from the session, [keywords] from the lexer, narrowed to [prefix].
     *
     * A prefix with no case-sensitive match is retried ignoring case (`gr` finds `Greeting`);
     * a prefix with matches keeps them exact, so `S` does not bury `String` under `s`-words.
     * The empty prefix lists the whole table — Ctrl+Space is "show me what there is".
     */
    fun merge(names: List<String>, keywords: Set<String>, prefix: String): List<String> {
        val unique = LinkedHashSet<String>(names.size + keywords.size)
        unique.addAll(names)
        unique.addAll(keywords)
        val sensitive = unique.filter { it.startsWith(prefix) }
        val matching = if (sensitive.isNotEmpty()) {
            sensitive
        } else {
            unique.filter { it.startsWith(prefix, ignoreCase = true) }
        }
        return matching.sortedWith(ORDER).take(LIMIT)
    }

    /** Case-insensitive first; the natural order breaks ties so the list is deterministic. */
    private val ORDER = compareBy<String>({ it.lowercase() }, { it })
}
