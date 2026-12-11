package ktsidle.app.editor

/**
 * What the caret is in the middle of writing, read from the text alone (tickets v6-02/03).
 *
 * Both typing aids need the same three answers: is the caret inside a string or comment
 * (then there is nothing to offer), where does the identifier chain start, and which part
 * of it is the prefix being typed. Keeping that in one pure object means the completion
 * popup and the call tip can never disagree about what `p.x` means.
 */
data class CompletionAt(
    /** Identifier chain before the dot, or empty for the session namespace. */
    val qualifier: String,
    /** The part already typed; the candidate replaces it. */
    val prefix: String,
    /** Offset where the replacement starts (the prefix, or the caret after a dot). */
    val start: Int,
    /** Caret offset the request was made for, so a late answer can be discarded. */
    val caret: Int
)

object CompletionText {

    /**
     * The identifier chain ending at the caret, or null when the caret is in a literal, a
     * comment, or after something that cannot be a receiver (`foo().`).
     *
     * A trailing dot means "show the members of what is to my left"; otherwise the last
     * segment is the prefix and the text before it is the qualifier.
     */
    fun completionAt(text: String, caret: Int): CompletionAt? {
        if (caret < 0 || caret > text.length) return null
        if (caret > 0 && literalMask(text)[caret - 1]) return null
        val start = chainStart(text, caret)
        val chain = text.substring(start, caret)
        val afterDot = chain.endsWith(".")
        val base = chain.removeSuffix(".").removeSuffix("?")
        if (invalidChain(chain, base)) return null
        val prefix = if (afterDot) "" else base.substringAfterLast('.')
        val qualifier = if (prefix.isEmpty()) base else base.dropLast(prefix.length).removeSuffix(".")
        return CompletionAt(
            qualifier = qualifier,
            prefix = prefix,
            start = caret - prefix.length,
            caret = caret
        )
    }

    /**
     * The callee before a `(` at the caret — `greet(` → `greet`, `p.greet(` → `p.greet`.
     *
     * Null when the caret is not right after `(`, when the chain contains a call
     * (`foo().greet(`), or when the text around it is a string or a comment: the hint is
     * about code, and a parenthesis in prose is not a call.
     */
    fun calleeAt(text: String, caret: Int): String? {
        if (caret <= 0 || caret > text.length) return null
        if (text[caret - 1] != '(') return null
        if (literalMask(text)[caret - 1]) return null
        val end = caret - 1
        if (end == 0) return null
        val start = chainStart(text, end)
        val callee = text.substring(start, end)
        if (callee.isEmpty() || !isChain(callee)) return null
        return callee
    }

    /**
     * A dot whose left side is not part of the chain belongs to a call or an operator
     * (`foo().`); a `?` that is not the safe-call suffix is not a receiver either.
     */
    private fun invalidChain(chain: String, base: String): Boolean =
        chain.startsWith(".") ||
            (chain.contains('?') && !chain.endsWith("?.")) ||
            (base.isNotEmpty() && !isChain(base))

    /** Start of the `ident(.ident)*` run that ends at [end]; stops at anything else. */
    private fun chainStart(text: String, end: Int): Int {
        var index = end
        while (index > 0) {
            val char = text[index - 1]
            when {
                char.isLetterOrDigit() || char == '_' -> index--
                char == '`' -> {
                    val open = text.lastIndexOf('`', index - 2)
                    if (open < 0) return index
                    index = open
                }
                char == '.' || char == '?' -> index--
                else -> return index
            }
        }
        return index
    }

    /** True when every dot-separated part is an identifier or a backticked one. */
    private fun isChain(chain: String): Boolean {
        if (chain.contains('(') || chain.contains(')')) return false
        val parts = chain.split('.')
        return parts.all(::isSegment)
    }

    private fun isSegment(part: String): Boolean {
        if (part.isEmpty()) return false
        if (part.length >= 2 && part.startsWith('`') && part.endsWith('`')) {
            return part.substring(1, part.length - 1).none { it == '\n' || it == '`' }
        }
        return part.all { it.isLetterOrDigit() || it == '_' }
    }
}
