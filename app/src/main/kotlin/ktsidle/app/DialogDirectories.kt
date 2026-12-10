package ktsidle.app

import java.io.File

/**
 * Where the next file dialog opens (ticket v4-06).
 *
 * Open and Save As share one remembered directory: the user's mental model is "the pile of
 * files I am working in", and two slots would only guarantee that one of them is wrong.
 * Persisted through [Settings] so it survives a restart; the in-memory default keeps tests
 * and `--acceptance` out of the user's registry.
 */
class DialogDirectories(
    private val settings: Settings = MemorySettings(),
    private val home: File = File(System.getProperty("user.home"))
) {

    /**
     * The directory this dialog should start in, or null to let the platform choose.
     *
     * Priority: the remembered directory while it still exists → the current document's own
     * directory → the user's home. A remembered path can point at a deleted folder or an
     * unplugged drive; handing it to the chooser would fail somewhere the user cannot see,
     * which is worse than starting one directory further up the chain.
     */
    fun start(current: File?): File? {
        settings.get(KEY)?.let(::File)?.takeIf { it.isDirectory }?.let { return it }
        current?.absoluteFile?.parentFile?.takeIf { it.isDirectory }?.let { return it }
        return home.takeIf { it.isDirectory }
    }

    /**
     * Remembers the directory of the file the user actually picked — not the one the dialog
     * opened in. Cancelling must leave the next dialog where this one started.
     */
    fun remember(chosen: File) {
        chosen.absoluteFile.parentFile?.takeIf { it.isDirectory }?.let { settings.put(KEY, it.absolutePath) }
    }

    private companion object {
        const val KEY = "dialogs/last-dir"
    }
}
