package ktsidle.core

/**
 * How bad a [ScriptDiagnostic] is. The compiler already distinguishes ERROR from WARNING in
 * its message prefix; the core keeps the distinction instead of throwing it away with the
 * prefix, so a future UI can colour them differently without re-parsing text (ADR-0011).
 */
enum class DiagnosticSeverity { Error, Warning, Info }

/**
 * One frame of a runtime failure, already filtered and classified by the core.
 *
 * [isUserCode] is true when the frame belongs to the snippet the user just ran. The mark is
 * made here rather than in the UI so `--selftest` and the tests see the same classification.
 * Library frames (anything the user pulled in through `@file:DependsOn`) are kept but marked,
 * because "your code on line 3 called commons-lang" is genuinely useful.
 */
data class ScriptFrame(
    val className: String,
    val methodName: String,
    val fileName: String?,
    val line: Int?,
    val isUserCode: Boolean
)

/**
 * One problem reported to the user.
 *
 * [path] is the document that was run, when there was one: an untitled script has no path,
 * and a shell fragment has neither path nor position because its line numbers describe the
 * fragment, not the editor (ticket 04).
 */
data class ScriptDiagnostic(
    val message: String,
    val severity: DiagnosticSeverity = DiagnosticSeverity.Error,
    val path: String? = null,
    val line: Int? = null,
    val column: Int? = null,
    val frames: List<ScriptFrame> = emptyList()
)

/**
 * Turns a [Throwable] into the frames worth showing.
 *
 * Only the throwable is needed: `JvmReplEvaluator` already hands the original object over
 * (`ReplEvalResult.Error.Runtime.cause`), so there is no reason to re-implement evaluation
 * or to parse a stack trace out of a string.
 */
internal object StackFrames {

    /** The compiler's name for a REPL snippet: `Line_0.main.kts`, `Line_12.main.kts`, … */
    private val USER_SCRIPT_FILE = Regex("""^Line_\d+\.main\.kts$""")

    /**
     * Executor, compiler and JDK plumbing. Dropped rather than marked: a reader can do
     * nothing with `kotlin.script.experimental.jvm.BasicJvmScriptEvaluator.eval`, and a dozen
     * of them would bury the one frame that points at their code.
     *
     * `ktsidle.` is our own runtime: `DefaultKtsSession.runSnippet` and the host's serve loop
     * sit between the snippet and the compiler, and they are never the user's fault.
     */
    private val INTERNAL_PREFIXES = listOf(
        "java.", "javax.", "jdk.", "sun.",
        "kotlin.", "org.jetbrains.kotlin.", "com.intellij.", "ktsidle."
    )

    /**
     * @param injectedLines lines the core prepended to the snippet (ADR-0014/ADR-0074); snippet lines
     *   are 1-based inside the *prepared* source, so they must be shifted back.
     */
    fun of(cause: Throwable, injectedLines: Int): List<ScriptFrame> =
        cause.stackTrace
            .filterNot { isInternal(it.className) }
            .map { element ->
                val user = element.fileName?.let(USER_SCRIPT_FILE::matches) == true
                ScriptFrame(
                    className = element.className,
                    methodName = element.methodName,
                    fileName = element.fileName,
                    line = element.lineNumber
                        .takeIf { it > 0 }
                        ?.let { if (user) (it - injectedLines).coerceAtLeast(1) else it },
                    isUserCode = user
                )
            }

    private fun isInternal(className: String): Boolean =
        INTERNAL_PREFIXES.any { className.startsWith(it) }
}
