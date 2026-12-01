package ktsidle.app

import java.io.File
import java.nio.charset.StandardCharsets

/** File handling for `.kts` scripts; UI-independent so it can be tested headless. */
object ScriptFiles {

    const val EXTENSION = "kts"
    private const val APP_NAME = "KTS IDLE"
    private const val UNTITLED = "未命名"

    fun read(file: File): String = file.readText(StandardCharsets.UTF_8)

    fun write(file: File, source: String) = file.writeText(source, StandardCharsets.UTF_8)

    /** `demo` becomes `demo.kts`; `notes.txt` and `demo.kts` keep their names. */
    fun withKtsExtension(file: File): File =
        if (file.name.contains('.')) file else File(file.parentFile, "${file.name}.$EXTENSION")

    fun title(file: File?, dirty: Boolean): String {
        val name = file?.name ?: UNTITLED
        val marker = if (dirty) "* " else ""
        return "$marker$name — $APP_NAME"
    }
}
