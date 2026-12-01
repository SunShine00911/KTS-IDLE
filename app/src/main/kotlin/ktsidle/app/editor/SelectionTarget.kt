package ktsidle.app.editor

/** What "Send to REPL" sends: the selection when there is one, otherwise the caret's line. */
object SelectionTarget {

    fun textAt(text: String, selectionStart: Int, selectionEnd: Int, caret: Int): String {
        val start = selectionStart.coerceIn(0, text.length)
        val end = selectionEnd.coerceIn(0, text.length)
        if (start != end) return text.substring(minOf(start, end), maxOf(start, end))

        val position = caret.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', position - 1).let { if (it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', position).let { if (it < 0) text.length else it }
        return text.substring(lineStart, lineEnd).trim()
    }
}
