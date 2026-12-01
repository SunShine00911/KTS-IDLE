package ktsidle.app.repl

/**
 * Bounded shell-style history: ↑ walks back through submissions, ↓ walks forward
 * and finally returns to whatever the user had typed before browsing.
 */
class SubmissionHistory(private val limit: Int = 200) {

    private val entries = ArrayList<String>()
    private var index = 0
    private var draft = ""

    fun record(line: String) {
        if (line.isBlank()) return
        entries += line
        if (entries.size > limit) entries.removeAt(0)
        index = entries.size
        draft = ""
    }

    fun previous(current: String): String? {
        if (entries.isEmpty()) return null
        if (index == entries.size) draft = current
        if (index > 0) index--
        return entries[index]
    }

    fun next(): String? {
        if (entries.isEmpty()) return null
        if (index < entries.size - 1) {
            index++
            return entries[index]
        }
        index = entries.size
        return draft
    }
}
