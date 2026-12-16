package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import java.io.File

/**
 * Command line of the bundle acceptance driver (ticket 07, ADR-0022):
 *
 * `kts-idle --acceptance [script.kts] [--dep=<script.kts>] [--screenshot=<file.png>]`
 *
 * The defaults are the scripts shipped next to the launcher, so `bin/kts-idle.bat
 * --acceptance` run from the bundle root needs no arguments.
 */
data class AcceptanceOptions(
    val script: File,
    val dependencyScript: File,
    val screenshot: File? = null
) {
    companion object {
        const val FLAG = "--acceptance"
        const val DEMO = "examples/demo.kts"
        const val DEPENDENCIES = "examples/dependencies.kts"

        private const val DEP = "--dep="
        private const val SCREENSHOT = "--screenshot="

        /** Null when this is not an acceptance run, so `main` can carry on normally. */
        fun parse(args: List<String>, text: AppText = UiText.current): AcceptanceOptions? {
            if (args.firstOrNull() != FLAG) return null
            var script = File(DEMO)
            var dependency = File(DEPENDENCIES)
            var screenshot: File? = null
            for (argument in args.drop(1)) {
                when {
                    argument.startsWith(DEP) -> dependency = File(valueOf(argument, DEP, text))
                    argument.startsWith(SCREENSHOT) -> screenshot = File(valueOf(argument, SCREENSHOT, text))
                    argument.startsWith("--") -> throw IllegalArgumentException(text.format("acceptance.argError", argument))
                    else -> script = File(argument)
                }
            }
            return AcceptanceOptions(script, dependency, screenshot)
        }

        /** `--dep=` with nothing after it is a typo, not "use the current directory". */
        private fun valueOf(argument: String, prefix: String, text: AppText): String {
            val value = argument.removePrefix(prefix).trim()
            require(value.isNotEmpty()) { text.format("acceptance.needPath", prefix) }
            return value
        }
    }
}
