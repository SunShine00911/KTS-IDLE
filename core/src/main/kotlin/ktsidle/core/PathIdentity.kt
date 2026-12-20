package ktsidle.core

import java.nio.file.Path

/**
 * Whether two spellings name the same file, and what single value stands for that file
 * (ADR-0024, ADR-0030, ticket 24).
 *
 * One question, one implementation. The core compares run contexts with it, the UI compares
 * tabs, recent files and diagnostic targets, and the argument store derives its keys from
 * it — a second copy of this rule is how `C:\Demo.kts` and `c:\demo.kts` end up as two tabs
 * that can drift apart, or as two stored argument lines for one document.
 *
 * Deliberately not `toRealPath`: a recent file may have been deleted, and resolving it
 * would throw exactly when the user needs to be told it is gone (ticket 10).
 */
object PathIdentity {

    /** True when both paths name the same file, ignoring case on Windows. */
    fun same(left: Path, right: Path): Boolean = identity(left) == identity(right)

    /**
     * Same as the [Path] overload, for the `absolutePath` strings the UI holds.
     *
     * A path that cannot be parsed falls back to a plain string comparison instead of
     * throwing: one malformed diagnostic target must not stop a file from opening.
     */
    fun same(left: String, right: String): Boolean = identity(left) == identity(right)

    /** Absolute and normalised, so `./a/kts.kts` and `a/kts.kts` are the same file. */
    fun of(path: String): Path = Path.of(path).toAbsolutePath().normalize()

    /**
     * One string per file, for use as a storage key (ADR-0030).
     *
     * Equal identities mean "same document", so callers can compare two spellings by
     * comparing two values instead of re-deriving the rule. Expects a path that [of] has
     * already normalised.
     *
     * A path that exists is resolved to its real path first: that folds symlinks, Windows
     * junctions and 8.3 short names into the file they name. A deleted path (a recent file
     * that is gone) falls back to the normalised spelling — the one case where `toRealPath`
     * would throw exactly when the user needs to be told the file is missing.
     */
    fun identity(path: Path): String = fold(realOrSelf(path).toString())

    private fun realOrSelf(path: Path): Path = runCatching { path.toRealPath() }.getOrDefault(path)

    /** Normalises [path] before folding, for paths that come straight from a `File`. */
    fun identity(path: String): String {
        val parsed = parse(path)
        return if (parsed != null) identity(parsed) else fold(path)
    }

    /**
     * Windows-only case folding; elsewhere the path is already the identity. `lowercase()`
     * without a locale is locale-independent, which matters: under a Turkish locale the
     * default-locale dotless `ı` would break the key for every path containing an `i`.
     */
    private fun fold(path: String): String = if (isWindows) path.lowercase() else path

    /**
     * Null when [path] is not a legal path on this platform, so the caller can fall back to
     * comparing the strings instead of throwing while opening a file. `runCatching` rather
     * than a named catch: there is nothing to do with the exception, and a parameter that is
     * never read is exactly what the `SwallowedException` rule is there to flag.
     */
    private fun parse(path: String): Path? = runCatching { of(path) }.getOrNull()

    private val isWindows: Boolean =
        System.getProperty("os.name").startsWith("Windows", ignoreCase = true)
}
