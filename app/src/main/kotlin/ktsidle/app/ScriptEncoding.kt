package ktsidle.app

import java.nio.charset.Charset

/**
 * The encodings this build reads and writes (ADR-0055).
 *
 * A closed enum rather than a bare `Charset`: the value has to be remembered on a tab, compared,
 * and listed in a menu, and `Charset` is none of those. [bom] is the mark the encoding puts at
 * the start of a file — UTF-8 and GB18030 put none, and UTF-16 is only supported *with* one,
 * because without it those bytes are indistinguishable from a broken UTF-8 file.
 *
 * GBK has no value of its own on purpose: it is a subset of [GB18030], and the two tables
 * disagree on 100 code points, so reading with one and writing with the other would rewrite a
 * file all by itself. One value, used in both directions, is what makes the round-trip exact.
 */
enum class ScriptEncoding(val label: String, val charset: Charset, val bom: ByteArray) {
    UTF8("UTF-8", Charsets.UTF_8, byteArrayOf()),
    UTF8_BOM("UTF-8 BOM", Charsets.UTF_8, byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())),
    UTF16LE("UTF-16LE", Charsets.UTF_16LE, byteArrayOf(0xFF.toByte(), 0xFE.toByte())),
    UTF16BE("UTF-16BE", Charsets.UTF_16BE, byteArrayOf(0xFE.toByte(), 0xFF.toByte())),
    GB18030("GB18030", Charset.forName("GB18030"), byteArrayOf());

    val hasBom: Boolean get() = bom.isNotEmpty()

    companion object {
        /** The encoding a leading mark announces, or null when the file carries none. */
        fun bomOf(bytes: ByteArray): ScriptEncoding? =
            entries.firstOrNull { it.hasBom && bytes.beginsWith(it.bom) }

        /** The encodings the reopen menu offers: one entry per way a file can be marked. */
        val rereadable: List<ScriptEncoding> = listOf(UTF8, UTF8_BOM, GB18030, UTF16LE, UTF16BE)
    }
}

internal fun ByteArray.beginsWith(prefix: ByteArray): Boolean =
    size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }
