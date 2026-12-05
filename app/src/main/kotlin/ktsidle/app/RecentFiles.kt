package ktsidle.app

import ktsidle.core.PathIdentity
import java.io.File

/**
 * The last files opened or saved, newest first, capped at [limit] (ticket 10).
 *
 * Paths are compared through [PathIdentity] — normalised, case-insensitive on Windows —
 * but never resolved with `toRealPath`: a recent file may have been deleted, and resolving
 * it would throw exactly when the user needs to be told it is gone.
 */
class RecentFiles(
    private val settings: Settings = PrefsSettings,
    private val limit: Int = 10
) {

    fun list(): List<File> = settings.get(KEY)
        ?.split(SEPARATOR)
        ?.filter { it.isNotBlank() }
        ?.map(::File)
        ?.take(limit)
        ?: emptyList()

    fun remember(file: File) {
        val path = file.absolutePath
        val kept = list().filterNot { PathIdentity.same(it.absolutePath, path) }
        save(listOf(File(path)) + kept)
    }

    fun forget(file: File) {
        val path = file.absolutePath
        save(list().filterNot { PathIdentity.same(it.absolutePath, path) })
    }

    private fun save(files: List<File>) {
        settings.put(KEY, files.take(limit).joinToString(SEPARATOR) { it.absolutePath })
    }

    private companion object {
        const val KEY = "recent/files"
        const val SEPARATOR = "\n"
    }
}
