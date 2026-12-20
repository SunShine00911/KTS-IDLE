package ktsidle.app

import ktsidle.core.PathIdentity
import java.io.File

/**
 * The last files opened or saved, newest first, capped at [limit] (ticket 10).
 *
 * The cap is 21 because that is what IDLE keeps: `editor.py` slices the list to
 * `len("1234567890ABCDEFGHIJK")`, the characters it uses as menu accelerators. It is not a
 * round number somebody liked (ticket v5-09).
 *
 * Paths are compared through [PathIdentity] — normalised, case-insensitive on Windows —
 * but never resolved with `toRealPath`: a recent file may have been deleted, and resolving
 * it would throw exactly when the user needs to be told it is gone.
 */
class RecentFiles(
    private val settings: Settings = MemorySettings(),
    private val limit: Int = DEFAULT_LIMIT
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

    /**
     * The entries that still exist on disk, with the dead ones written out of the store
     * (ticket 40). Called when the menu is refreshed: a deleted script would otherwise keep
     * a place in the ten forever and only fail when clicked.
     *
     * Deliberately not folded into [list]: that one is a pure read of the store, and the
     * tests (and the ticket) treat ordering as its job, not existence.
     */
    fun prune(): List<File> {
        val all = list()
        // Only a file missing from an existing folder is proof of deletion. A path whose
        // folder is unreachable (unmounted drive, offline share) is kept in the store: one
        // save while the drive is away must not erase the entry for good.
        val gone = all.filter { !it.isFile && it.parentFile?.exists() == true }
        if (gone.isNotEmpty()) {
            val keep = all.filterNot { it in gone }
            save(keep)
        }
        return all.filter { it.isFile }
    }

    private fun save(files: List<File>) {
        settings.put(KEY, files.take(limit).joinToString(SEPARATOR) { it.absolutePath })
    }

    private companion object {
        const val KEY = "recent/files"
        const val SEPARATOR = "\n"

        /** IDLE's `ulchars` length — `1-9`, `0`, `A-K` (ticket v5-09). */
        const val DEFAULT_LIMIT = 21
    }
}
