package ktsidle.app

import ktsidle.core.PathIdentity
import java.io.File
import java.security.MessageDigest

/**
 * One piece of text each document remembers, keyed by the document's identity.
 *
 * Two instances exist: the argument line ([RunArguments]) and the standard input
 * ([StandardInput]). They share every rule — per document, hashed key, its own LRU — and
 * differ only in the key prefix, so the rules live here once instead of twice.
 *
 * The raw text is stored, never a parsed form, so a dialog can reopen showing exactly what
 * the user wrote.
 *
 * Keys are derived, never the path: `Preferences` treats `/` as a node separator on Unix
 * and escapes backslashes on Windows, so a path is not a legal key on both platforms
 * (ADR-0030 has the probe). The order key keeps the readable identities, which is what makes
 * an opaque key debuggable at all.
 */
class PerDocumentText(
    private val prefix: String,
    private val orderKey: String,
    private val settings: Settings,
    private val limit: Int
) {

    /** The text recorded for [file]; empty when it has none, or when it has no path yet. */
    fun of(file: File?): String {
        val identity = identityOf(file) ?: return ""
        return settings.get(keyOf(identity)) ?: ""
    }

    /**
     * Records [text] for [file]. Empty text removes the entry instead of storing a blank:
     * clearing the field is the user saying this document has none, and a stored blank
     * would still hold one of the [limit] slots.
     *
     * A document with no path keeps its text in memory only — there is no key to derive,
     * and inventing one would make two untitled tabs share a slot.
     */
    fun remember(file: File?, text: String) {
        val identity = identityOf(file) ?: return
        if (text.isEmpty()) {
            settings.remove(keyOf(identity))
            writeOrder(order().filterNot { it == identity })
            return
        }
        settings.put(keyOf(identity), text)
        val kept = listOf(identity) + order().filterNot { it == identity }
        // Anything past the limit loses its key now: a stale value nobody can reach is
        // still a registry row, and "recent" is the only guarantee this store makes.
        kept.drop(limit).forEach { settings.remove(keyOf(it)) }
        writeOrder(kept.take(limit))
    }

    /** Most recently recorded first, as identities rather than paths (ADR-0030). */
    private fun order(): List<String> = settings.get(orderKey)
        ?.split(SEPARATOR)
        ?.filter { it.isNotBlank() }
        ?: emptyList()

    private fun writeOrder(identities: List<String>) {
        if (identities.isEmpty()) settings.remove(orderKey) else settings.put(orderKey, identities.joinToString(SEPARATOR))
    }

    private fun identityOf(file: File?): String? = file?.let { PathIdentity.identity(it.absolutePath) }

    /**
     * SHA-256 of the identity, first 16 bytes as hex. A digest rather than the path itself
     * because the key has to be a single `Preferences` name on every platform; 32 hex
     * characters also stay well under the length limit.
     */
    private fun keyOf(identity: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return prefix + digest.take(HASH_BYTES).joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }

    private companion object {
        const val SEPARATOR = "\n"
        const val HASH_BYTES = 16
    }
}

/**
 * The argument line each document was last run with (ADR-0030, ticket 25).
 *
 * Per document rather than one global memory. The old shape recorded whatever was typed in
 * *some* tab, so opening a second script and pressing Ctrl+Shift+F5 prefilled it with the
 * first one's inputs — and Return, the default action, sent them. Arguments belong to the
 * document for the same reason its undo history does: they say how *this* script runs.
 *
 * The raw text is stored, not the parsed list, so the dialog reopens showing the quotes the
 * user wrote; [Arguments.parse] runs once, when the user confirms.
 */
class RunArguments(
    settings: Settings = MemorySettings(),
    limit: Int = 10
) {
    private val store = PerDocumentText("run/args/", "run/args/order", settings, limit)

    /** The line recorded for [file]; empty when it has none, or when it has no path yet. */
    fun of(file: File?): String = store.of(file)

    /** Records [text] for [file]; empty text removes the entry. */
    fun remember(file: File?, text: String) = store.remember(file, text)
}

/**
 * The standard input each document was last run with (ADR-0037, ticket 31).
 *
 * Same shape and the same reasons as [RunArguments]: input is how *this* script runs, so
 * switching tabs must not hand it another document's data. Kept as raw text — newlines are
 * meaningful here, unlike the argument line, and the dialog shows what the user typed.
 */
class StandardInput(
    settings: Settings = MemorySettings(),
    limit: Int = 10
) {
    private val store = PerDocumentText("run/stdin/", "run/stdin/order", settings, limit)

    /** The text recorded for [file]; empty when it has none, or when it has no path yet. */
    fun of(file: File?): String = store.of(file)

    /** Records [text] for [file]; empty text removes the entry. */
    fun remember(file: File?, text: String) = store.remember(file, text)
}
