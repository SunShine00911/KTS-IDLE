package ktsidle.app.ui

import java.awt.Component
import javax.swing.JOptionPane

/**
 * A question whose answers are a fixed list, returned as the index the user picked.
 *
 * The window asks seven of these — a deleted file, an externally changed file, an overwrite,
 * a replace, a running script at quit, an unsaved tab at close — and each one was six lines
 * of the same `showOptionDialog` argument list. The parameter list is long enough that the
 * copies had already started to disagree about which one was the initial answer.
 *
 * `optionType` and `messageType` stay parameters because they are not decoration: the two
 * three-answer questions and the four two-answer ones do not read the same, and passing the
 * same value everywhere would be a change of behaviour dressed as a cleanup.
 */
internal fun askChoice(
    parent: Component,
    message: String,
    title: String,
    options: Array<String>,
    initial: String = options.first(),
    optionType: Int = JOptionPane.YES_NO_OPTION,
    messageType: Int = JOptionPane.WARNING_MESSAGE
): Int = JOptionPane.showOptionDialog(
    parent,
    message,
    title,
    optionType,
    messageType,
    null,
    options,
    initial
)
