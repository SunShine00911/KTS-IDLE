package ktsidle.app

import ktsidle.core.PathIdentity
import java.io.File
import java.security.MessageDigest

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
 *
 * Keys are derived, never the path: `Preferences` treats `/` as a node separator on Unix
 * and escapes backslashes on Windows, so a path is not a legal key on both platforms
 * (ADR-0030 has the probe). [ORDER] keeps the readable paths, which is what makes an opaque
 * key debuggable at all.
 */
class RunArguments(
    private val settings: Settings = PrefsSettings,
    private val limit: Int = 10
) {

    /** The line recorded for [file]; empty when it has none, or when it has no path yet. */
    fun of(file: File?): String {
        val identity = identityOf(file) ?: return ""
        return settings.get(keyOf(identity)) ?: ""
    }

    /**
     * Records [text] for [file]. Empty text removes the entry instead of storing a blank:
     * clearing the field is the user saying this document has no arguments, and a stored
     * blank would still hold one of the [limit] slots.
     *
     * A document with no path keeps its line in memory only — there is no key to derive,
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
    private fun order(): List<String> = settings.get(ORDER)
        ?.split(SEPARATOR)
        ?.filter { it.isNotBlank() }
        ?: emptyList()

    private fun writeOrder(identities: List<String>) {
        if (identities.isEmpty()) settings.remove(ORDER) else settings.put(ORDER, identities.joinToString(SEPARATOR))
    }

    private fun identityOf(file: File?): String? = file?.let { PathIdentity.identity(it.absolutePath) }

    /**
     * SHA-256 of the identity, first 16 bytes as hex. A digest rather than the path itself
     * because the key has to be a single `Preferences` name on every platform; 32 hex
     * characters also stay well under the length limit.
     */
    private fun keyOf(identity: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return PREFIX + digest.take(HASH_BYTES).joinToString("") { byte ->
            (byte.toInt() and 0xFF).toString(16).padStart(2, '0')
        }
    }

    private companion object {
        const val PREFIX = "run/args/"
        const val ORDER = "run/args/order"
        const val SEPARATOR = "\n"
        const val HASH_BYTES = 16
    }
}
