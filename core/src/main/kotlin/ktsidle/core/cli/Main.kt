package ktsidle.core.cli

import ktsidle.core.DefaultKtsSession
import java.io.File

/** Throwaway harness so the execution core can be demoed before the UI exists. */
fun main(args: Array<String>) {
    if (args.isEmpty()) {
        println("usage: ./gradlew :core:runScript --args=<script.kts>")
        return
    }

    val file = File(args[0])
    val result = DefaultKtsSession().executeScript(file.readText(), file.absolutePath)

    print(result.stdout)
    if (result.stderr.isNotBlank()) System.err.print(result.stderr)
    result.errors.forEach { System.err.println("[error] ${it.message}") }
}
