package ktsidle.app.ui

import java.awt.event.ActionEvent
import javax.swing.AbstractAction
import javax.swing.text.DefaultEditorKit
import javax.swing.text.JTextComponent

/**
 * Wraps the three clipboard actions a text component installs by default, so a clipboard the
 * system refuses becomes a reported failure instead of an exception on the event thread
 * (ADR-0069). The action map stays the single dispatch point: key bindings, context menus
 * and programmatic `copy()`/`cut()`/`paste()` all go through the same guarded entries.
 */
internal fun JTextComponent.guardClipboardActions(onFailure: (Throwable) -> Unit) {
    for (name in listOf(DefaultEditorKit.cutAction, DefaultEditorKit.copyAction, DefaultEditorKit.pasteAction)) {
        val delegate = actionMap.get(name) ?: continue
        actionMap.put(
            name,
            object : AbstractAction() {
                override fun actionPerformed(event: ActionEvent) {
                    try {
                        delegate.actionPerformed(event)
                    } catch (failure: Exception) {
                        onFailure(failure)
                    }
                }

                override fun isEnabled(): Boolean = delegate.isEnabled
            }
        )
    }
}

/**
 * Runs the component's own clipboard action by name. Used by the edit menu for the REPL and
 * find fields because `JTextComponent.copy()` bypasses the action map and would not be guarded.
 */
internal fun JTextComponent.runClipboardAction(name: String) {
    dispatchAction(actionMap, name, name, ActionEvent(this, ActionEvent.ACTION_PERFORMED, name))
}
