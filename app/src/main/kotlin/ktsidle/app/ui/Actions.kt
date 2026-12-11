package ktsidle.app.ui

import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.KeyStroke

/**
 * The three shapes of "a lambda is an [Action]" the window keeps needing.
 *
 * Before this file the same anonymous subclass was written out 22 times across seven files,
 * and three files had grown their own private `bind`/`action` helper on top of it — three
 * spellings of one idea, none of which could be fixed for all call sites at once.
 *
 * Nothing here decides *where* a key belongs: the menu is the registry (ADR-0031), and a
 * component repeats only the keys that act on its own text. These are the mechanics.
 */

/** A named action whose body is [body]; [accelerator] is shown by the menu that hosts it. */
internal fun action(name: String, accelerator: KeyStroke? = null, body: () -> Unit): Action =
    object : AbstractAction(name) {
        init {
            if (accelerator != null) putValue(ACCELERATOR_KEY, accelerator)
        }

        override fun actionPerformed(event: ActionEvent) = body()
    }

/**
 * Binds [body] to [key] under [name] in [target]'s own input map.
 *
 * The action goes into the same component's action map because that is the only map this
 * input map can reach; a name without an action behind it would swallow the keystroke.
 */
internal fun JComponent.bindKey(key: KeyStroke, name: String, body: () -> Unit) {
    inputMap.put(key, name)
    actionMap.put(name, action(name, body = body))
}

/**
 * Binds [body] to [key] while the window has focus — `WHEN_IN_FOCUSED_WINDOW` rather than
 * `WHEN_FOCUSED`, because the point is that the key works with the caret in the editor, the
 * REPL input or the find bar (ADR-0031).
 */
internal fun JComponent.bindWindowKey(key: KeyStroke, name: String, body: () -> Unit) {
    getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(key, name)
    actionMap.put(name, action(name, body = body))
}

/** The modifier mask the platform uses for menu accelerators (`Ctrl` or `Cmd`). */
internal val menuShortcutMask: Int
    get() = java.awt.Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx
