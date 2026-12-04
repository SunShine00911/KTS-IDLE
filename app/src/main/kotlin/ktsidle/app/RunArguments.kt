package ktsidle.app

/**
 * The last argument line the user typed (ticket 08).
 *
 * One global memory rather than one per file: arguments are usually a habit ("--verbose"),
 * and a per-file map would need a key that survives renames. The raw text is stored, not
 * the parsed list, so the dialog reopens showing the quotes the user wrote.
 */
class RunArguments(private val settings: Settings = PrefsSettings) {

    fun last(): String = settings.get(KEY) ?: ""

    fun remember(text: String) = settings.put(KEY, text)

    private companion object {
        const val KEY = "run/args"
    }
}
