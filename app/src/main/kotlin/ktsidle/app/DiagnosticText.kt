package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import ktsidle.core.ScriptDiagnostic
import ktsidle.core.ScriptFrame

/** Where a click in the console should take the editor. [path] is null for an untitled script. */
data class JumpTarget(val path: String?, val line: Int, val column: Int?)

/** A piece of one console line. Only segments that carry a [target] are clickable. */
data class Segment(val text: String, val target: JumpTarget? = null)

/** One physical console line produced by a diagnostic; frames are indented one step. */
data class DiagnosticLine(
    val segments: List<Segment>,
    val isFrame: Boolean = false,
    /** A frame from a library the script pulled in: shown, but in a lighter grey. */
    val isLibrary: Boolean = false
) {
    val text: String get() = segments.joinToString("") { it.text }
}

/**
 * Turns a [ScriptDiagnostic] into console lines (ticket 04).
 *
 * The first line is the headline: the exception type for a runtime failure, `行 L, 列 C` for
 * a compile error, and a plain `错误:` for anything without a position. Frames follow, and
 * only the `file:line` fragment inside a user frame becomes a link — not the whole line,
 * because a console where everything is underlined is a console where nothing is.
 */
object DiagnosticText {

    fun render(diagnostic: ScriptDiagnostic, text: AppText = UiText.current): List<DiagnosticLine> =
        listOf(headline(diagnostic, text)) + diagnostic.frames.map { frameLine(diagnostic.path, it, text) }

    private fun headline(diagnostic: ScriptDiagnostic, text: AppText): DiagnosticLine {
        val line = diagnostic.line
        if (line != null) {
            // The position itself is the link: S3 asks that a compile error can be clicked
            // through to the same line and column the compiler reported.
            val position = text.format("diagnostic.line", line) +
                (diagnostic.column?.let { text.format("console.positionColumn", it) } ?: "")
            return DiagnosticLine(
                listOf(
                    Segment(position, JumpTarget(diagnostic.path, line, diagnostic.column)),
                    Segment(": ${diagnostic.message}")
                )
            )
        }
        // A failure with frames is an exception: the type already says what went wrong, and
        // an extra "错误:" in front would just be noise. Everything else keeps the prefix.
        val plain = if (diagnostic.frames.isEmpty()) text.format("diagnostic.errorPrefix", diagnostic.message) else diagnostic.message
        return DiagnosticLine(listOf(Segment(plain)))
    }

    private fun frameLine(path: String?, frame: ScriptFrame, text: AppText): DiagnosticLine {
        val name = "${frame.className}.${frame.methodName}"
        val number = frame.line
        val file = frame.fileName
        val location = if (file == null) null else if (number == null) file else "$file:$number"

        if (!frame.isUserCode) {
            // Kept, but marked: "your code called commons-lang here" is useful, a wall of
            // library frames pretending to be your own code is not.
            val suffix = location?.let { " ($it)" } ?: ""
            return DiagnosticLine(
                listOf(Segment(text.format("diagnostic.libraryFrame", name, suffix))),
                isFrame = true,
                isLibrary = true
            )
        }
        if (location == null || number == null) {
            return DiagnosticLine(
                listOf(Segment(text.format("diagnostic.frameNoLocation", name))),
                isFrame = true
            )
        }
        return DiagnosticLine(
            listOf(
                Segment(text.format("diagnostic.framePrefix", name)),
                Segment(location, JumpTarget(path, number, null)),
                Segment(text["diagnostic.frameSuffix"])
            ),
            isFrame = true
        )
    }

    /** Fallback for sinks that only take text: same words, no links. */
    fun plainText(diagnostic: ScriptDiagnostic, text: AppText = UiText.current): String =
        render(diagnostic, text).joinToString("") { it.text + "\n" }
}
