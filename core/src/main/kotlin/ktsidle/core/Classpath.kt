package ktsidle.core

import java.io.File

/**
 * Turns the parent's classpath into entries a second JVM can use from **any** working
 * directory.
 *
 * `System.getProperty("java.class.path")` is not what the JVM actually loaded: the launcher
 * passes `-cp "%APP_HOME%\lib\*"` and the property keeps the literal wildcard. Handing that
 * string to the execution process makes the wildcard relative to *its* cwd. Today both
 * processes start in the same directory, so it works by accident; the moment the child is
 * started next to the script (the open question in README 已知问题 4), `HostMain` would not
 * be found and every run would fail with "无法启动执行进程" (ADR-0023, ticket 51).
 *
 * Expansion mirrors the JVM's own rule: an entry ending in `*` means the `.jar` files in
 * that directory, not its subdirectories, in name order.
 */
internal object Classpath {

    /** [raw] with every entry absolute and every wildcard expanded. Falls back to [raw]. */
    fun absolutize(raw: String, baseDir: File = File(System.getProperty("user.dir"))): String {
        val expanded = raw.split(File.pathSeparator)
            .filter { it.isNotBlank() }
            .flatMap { entry -> expand(entry.trim(), baseDir) }
        // An empty answer would spawn a JVM with no classpath at all; keeping the original at
        // least preserves whatever the caller meant, and the failure then names the real path.
        return if (expanded.isEmpty()) raw else expanded.joinToString(File.pathSeparator)
    }

    private fun expand(entry: String, baseDir: File): List<String> {
        if (entry != "*" && !entry.endsWith("/*") && !entry.endsWith("\\*")) {
            return listOf(resolve(entry, baseDir).absolutePath)
        }
        val directory = resolve(if (entry == "*") "." else entry.dropLast(2), baseDir)
        return directory.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".jar", ignoreCase = true) }
            ?.sortedBy { it.name }
            ?.map { it.absolutePath }
            .orEmpty()
    }

    private fun resolve(entry: String, baseDir: File): File =
        File(entry).let { candidate -> if (candidate.isAbsolute) candidate else File(baseDir, entry) }
}
