package ktsidle.app

/** One line of the shortcut reference: where it lives, what to press, what happens. */
internal data class ShortcutEntry(val group: String, val keys: String, val what: String)
