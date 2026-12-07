package ktsidle.app.editor

/**
 * Finds the bracket that pairs with the one next to the caret (ADR-0040, ticket 44).
 *
 * Only two characters wide by design: highlighting the whole expression, which is IDLE's
 * default style (`config-extensions.def:16`), paints every layer of `f(g(h(x)))` and stops
 * answering "which one does this close". Both ends answer it at the same cost.
 *
 * Brackets inside strings and comments do not pair, which is why this asks
 * [literalMask] — the same lexer the highlighter uses.
 */
object BracketMatch {

    private const val OPENERS = "([{"
    private const val CLOSERS = ")]}"

    /**
     * The two offsets of the pair around [caret], smaller first, or null when the caret is
     * not next to a paired bracket.
     *
     * Two candidate positions, in this order: the character just left of the caret (what the
     * user has just typed, IDLE's `insert-1c`) and the character at the caret (a caret parked
     * in front of an opener). Not being next to a bracket at all returns before the text is
     * lexed, so ordinary caret movement pays nothing.
     */
    fun pairAround(text: String, caret: Int): Pair<Int, Int>? {
        val at = caret.coerceIn(0, text.length)
        val candidates = intArrayOf(at - 1, at)
            .filter { it in text.indices && (text[it] in OPENERS || text[it] in CLOSERS) }
        if (candidates.isEmpty()) return null

        val literal = literalMask(text)
        for (candidate in candidates.filterNot { literal[it] }) {
            val partner = partnerOf(text, candidate, literal)
            if (partner != null) return minOf(candidate, partner) to maxOf(candidate, partner)
        }
        return null
    }

    private fun partnerOf(text: String, index: Int, literal: BooleanArray): Int? {
        val bracket = text[index]
        return if (bracket in OPENERS) {
            scan(text, index, step = 1, opener = bracket, literal = literal)
        } else {
            val opener = openerFor(bracket) ?: return null
            scan(text, index, step = -1, opener = opener, literal = literal)
        }
    }

    /**
     * Walks away from [index] keeping a depth count, so nested brackets of the same kind are
     * stepped over. The bracket at [index] is not counted, which is what lets a backward scan
     * start on the closer and still find something.
     *
     * Which character ends the pair depends on the direction: going forwards it is the closer,
     * going backwards it is the opener.
     */
    private fun scan(text: String, index: Int, step: Int, opener: Char, literal: BooleanArray): Int? {
        val closer = closerFor(opener) ?: return null
        val ending = if (step > 0) closer else opener
        val nesting = if (step > 0) opener else closer
        var depth = 0
        var offset = index + step
        while (offset in text.indices) {
            when {
                literal[offset] -> Unit
                text[offset] == nesting -> depth++
                text[offset] == ending && depth == 0 -> return offset
                text[offset] == ending -> depth--
            }
            offset += step
        }
        return null
    }

    private fun openerFor(closer: Char): Char? = when (closer) {
        ')' -> '('
        ']' -> '['
        '}' -> '{'
        else -> null
    }

    private fun closerFor(opener: Char): Char? = when (opener) {
        '(' -> ')'
        '[' -> ']'
        '{' -> '}'
        else -> null
    }
}
