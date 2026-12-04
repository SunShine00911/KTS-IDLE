package ktsidle.app.repl

/**
 * Bounded shell-style history: ↑ walks back through submissions, ↓ walks forward
 * and finally returns to whatever the user had typed before browsing.
 *
 * Browsing is prefix-filtered (ticket 03): starting from a draft of `pri` offers only the
 * entries that begin with `pri`. The draft comes back as soon as the walk runs past the
 * newest match, so a half-typed line is never lost.
 */
class SubmissionHistory(private val limit: Int = 200) {

    private val entries = ArrayList<String>()

    /** Entries currently on offer; rebuilt from the draft each time a walk starts. */
    private var matches: List<String> = emptyList()

    /** Index into [matches]; `matches.size` means "showing the draft". */
    private var index = 0
    private var draft = ""

    fun record(line: String) {
        if (line.isBlank()) return
        entries += line
        if (entries.size > limit) entries.removeAt(0)
        matches = entries.toList()
        index = matches.size
        draft = ""
    }

    fun previous(current: String): String? {
        if (entries.isEmpty()) return null
        if (index == matches.size) {
            draft = current
            matches = offeredFor(current)
            index = matches.size
        }
        if (index == 0) return matches.firstOrNull()
        index--
        return matches[index]
    }

    /**
     * Entries a walk starting from [current] may offer.
     *
     * A typed fragment filters the walk, but only when it actually matches something: with a
     * draft of `half typed` a strict filter would make ↑ do nothing at all, silently removing
     * the plain "recall the last command" behaviour every shell has. So an unmatched draft
     * falls back to the whole history.
     */
    private fun offeredFor(current: String): List<String> {
        val prefix = current.trim()
        if (prefix.isEmpty()) return entries.toList()
        val filtered = entries.filter { it.startsWith(prefix) }
        return filtered.ifEmpty { entries.toList() }
    }

    fun next(): String? {
        if (entries.isEmpty()) return null
        if (index < matches.size - 1) {
            index++
            return matches[index]
        }
        index = matches.size
        return draft
    }
}
