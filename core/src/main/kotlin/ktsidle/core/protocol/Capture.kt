package ktsidle.core.protocol

import ktsidle.core.i18n.CoreText

/**
 * How much of one captured stream a response may carry (ADR-0042).
 *
 * [MAX_FRAME_BYTES] is a wire guard, not a quota for the user's script. When a runaway
 * `println` ran into it, the old path threw inside the child, the parent saw a broken pipe
 * and the window said "执行进程通信中断" — the run's whole output was lost *and* the message
 * named a cause that did not happen.
 *
 * The child therefore truncates before the frame exists, keeps the tail and says so in the
 * text the user is already reading. Three capped streams plus diagnostics stay well below
 * one frame.
 */
object Capture {

    /** Per stream, in UTF-8 bytes. stdout and stderr are the two that fill up. */
    const val MAX_STREAM_BYTES: Int = 8 * 1024 * 1024

    /** A value is rendered on one line; a megabyte of it is already unreadable. */
    const val MAX_VALUE_BYTES: Int = 1 * 1024 * 1024

    /**
     * [text], or its last [maxBytes] UTF-8 bytes preceded by a marker saying how much is
     * missing. The tail is kept because that is where a loop's latest line and an
     * exception's cause are; the head of a long dump is usually a header.
     */
    fun limit(text: String, maxBytes: Int = MAX_STREAM_BYTES): String {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size <= maxBytes) return text

        // A byte budget is not a char budget: UTF-8 uses one to four bytes per point, so the
        // starting offset is only a guess that is then corrected downwards.
        var start = (text.length - maxBytes).coerceAtLeast(0)
        // Never begin inside a surrogate pair; a lone half would be encoded as '?' and make
        // the reported count wrong.
        if (start > 0 && Character.isLowSurrogate(text[start])) start++
        var kept = text.substring(start).toByteArray(Charsets.UTF_8).size
        while (kept > maxBytes && start < text.length) {
            val codePoint = text.codePointAt(start)
            kept -= String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
            start += Character.charCount(codePoint)
        }

        val dropped = bytes.size - kept
        val megabytes = maxBytes / (1024 * 1024)
        val limit = if (megabytes > 0) {
            CoreText.format("core.capture.limitMb", megabytes)
        } else {
            CoreText.format("core.capture.limitBytes", maxBytes)
        }
        return CoreText.format("core.capture.truncatedHead", dropped, limit) + text.substring(start)
    }
}
