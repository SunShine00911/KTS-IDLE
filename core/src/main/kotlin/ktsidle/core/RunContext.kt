package ktsidle.core

import java.nio.file.Path

/**
 * What a script run is bound to: the document it came from and the command-line arguments
 * it should see (ADR-0024).
 *
 * `__FILE__` and `args` are final members of the script class, fixed when the execution
 * process spawns. There is no way to change them for a single request, so the context is
 * compared as a whole: same document and same arguments means "reuse the session".
 */
data class RunContext(val path: Path, val args: List<String>) {

    /** Name shown in the console when the session is reset because the context changed. */
    val displayName: String get() = path.fileName?.toString() ?: path.toString()

    fun sameAs(other: RunContext): Boolean = args == other.args && PathIdentity.same(path, other.path)

    companion object {
        /** Normalises [path] so two spellings of the same file compare equal. */
        fun of(path: String, args: List<String>): RunContext = RunContext(PathIdentity.of(path), args.toList())
    }
}

/**
 * A run was requested for a document that has not been saved yet (ADR-0024).
 *
 * The core refuses rather than inventing a path: a made-up `__FILE__` is worse than a
 * refusal, because it silently points relative-path reads at the wrong directory.
 */
class MissingRunContextException(message: String = "文档尚未保存，无法运行") : IllegalStateException(message)
