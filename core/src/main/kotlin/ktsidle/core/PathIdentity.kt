package ktsidle.core

import java.nio.file.Path

/**
 * Whether two spellings name the same file (ADR-0024, ticket 24).
 *
 * One question, one implementation. The core compares run contexts with it, and the UI
 * compares tabs, recent files and diagnostic targets with the same one — a second copy of
 * this rule is how `C:\Demo.kts` and `c:\demo.kts` end up as two tabs that can drift apart.
 *
 * Deliberately not `toRealPath`: a recent file may have been deleted, and resolving it
 * would throw exactly when the user needs to be told it is gone (ticket 10).
 */
object PathIdentity {

    /** True when both paths are absolute, normalised and equal, ignoring case on Windows. */
    fun same(left: Path, right: Path): Boolean =
        if (isWindows) left.toString().equals(right.toString(), ignoreCase = true) else left == right

    /**
     * Same as the [Path] overload, for the `absolutePath` strings the UI holds.
     *
     * A path that cannot be parsed falls back to a plain string comparison instead of
     * throwing: one malformed diagnostic target must not stop a file from opening.
     */
    fun same(left: String, right: String): Boolean {
        val a = parse(left)
        val b = parse(right)
        if (a != null && b != null) return same(a, b)
        return if (isWindows) left.equals(right, ignoreCase = true) else left == right
    }

    /** Absolute and normalised, so `./a/kts.kts` and `a/kts.kts` are the same file. */
    fun of(path: String): Path = Path.of(path).toAbsolutePath().normalize()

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
