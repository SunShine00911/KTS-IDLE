package ktsidle.core

import ktsidle.core.i18n.CoreText

import java.nio.file.Path

/**
 * What a script run is bound to: the document it came from, the command-line arguments it
 * should see, and the working directory its process is spawned in (ADR-0024, ADR-0072).
 *
 * `__FILE__`, `args` and the working directory are fixed when the execution process spawns.
 * There is no way to change them for a single request, so the context is compared as a
 * whole: same document, same arguments and same directory means "reuse the session".
 */
data class RunContext(val path: Path, val args: List<String>, val workingDirectory: Path) {

    /** Name shown in the console when the session is reset because the context changed. */
    val displayName: String get() = path.fileName?.toString() ?: path.toString()

    /**
     * Same document, same arguments and same working directory means "reuse the session".
     *
     * The document half goes through [PathIdentity.identity] so this comparison and the
     * one the UI uses for tabs cannot disagree (ADR-0030) — a context that looks like the
     * same file here has to look like the same file there. The directory half uses
     * [PathIdentity.same] for the same reason: `C:\Scripts` and `c:\scripts` spawn the
     * child in the same place on Windows.
     */
    fun sameAs(other: RunContext): Boolean =
        args == other.args &&
            PathIdentity.identity(path) == PathIdentity.identity(other.path) &&
            PathIdentity.same(workingDirectory, other.workingDirectory)

    companion object {
        /**
         * Normalises [path] so two spellings of the same file compare equal, and resolves
         * the working directory: an explicit [workingDirectory] is used as given (still
         * normalised), while `null` means "the document's own folder" (ADR-0072). A path
         * with no parent — a filesystem root — keeps itself rather than becoming null.
         */
        fun of(path: String, args: List<String>, workingDirectory: String? = null): RunContext {
            val document = PathIdentity.of(path)
            val directory = if (workingDirectory == null) {
                document.parent ?: document
            } else {
                PathIdentity.of(workingDirectory)
            }
            return RunContext(document, args.toList(), directory)
        }
    }
}

/**
 * A run was requested for a document that has not been saved yet (ADR-0024).
 *
 * The core refuses rather than inventing a path: a made-up `__FILE__` is worse than a
 * refusal, because it silently points relative-path reads at the wrong directory.
 */
class MissingRunContextException(message: String = CoreText["core.runContext.missing"]) : IllegalStateException(message)
