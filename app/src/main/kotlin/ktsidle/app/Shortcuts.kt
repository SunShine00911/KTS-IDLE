package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import java.awt.Component
import java.awt.Dimension
import java.awt.Toolkit
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.JOptionPane
import javax.swing.JScrollPane
import javax.swing.JTable
import javax.swing.KeyStroke
import javax.swing.table.DefaultTableModel

/**
 * `Ctrl+Shift+F5`, the way the keycaps spell it. `KeyStroke.toString()` yields
 * `ctrl shift pressed F5`, which is a debugging string, not something to show a user.
 */
internal fun keyText(stroke: KeyStroke): String {
    val parts = mutableListOf<String>()
    val modifiers = stroke.modifiers
    if (modifiers and InputEvent.CTRL_DOWN_MASK != 0) parts += "Ctrl"
    if (modifiers and InputEvent.ALT_DOWN_MASK != 0) parts += "Alt"
    if (modifiers and InputEvent.SHIFT_DOWN_MASK != 0) parts += "Shift"
    if (modifiers and InputEvent.META_DOWN_MASK != 0) parts += "Meta"
    parts += keyName(stroke.keyCode)
    return parts.joinToString("+")
}

private fun keyName(code: Int): String = when (code) {
    KeyEvent.VK_SLASH -> "/"
    KeyEvent.VK_EQUALS -> "="
    KeyEvent.VK_MINUS -> "-"
    else -> KeyEvent.getKeyText(code)
}

/**
 * Reads the accelerators off the menu bar instead of restating them. A reference that is
 * written twice drifts: the menu is the thing that actually binds the key, so it stays the
 * only place where a binding is declared and the dialog merely reports what is there.
 */
internal fun menuShortcuts(menuBar: JMenuBar): List<ShortcutEntry> =
    (0 until menuBar.menuCount).flatMap { index ->
        val menu = menuBar.getMenu(index)
        (0 until menu.menuComponentCount).mapNotNull { position ->
            val item = menu.getMenuComponent(position) as? JMenuItem ?: return@mapNotNull null
            val accelerator = item.accelerator ?: return@mapNotNull null
            ShortcutEntry(menu.text, keyText(accelerator), item.text)
        }
    }

/**
 * Shortcuts that no menu holds (ADR-0031): switching tabs is done by pointing at the tab, and
 * centring the caret's line is a key in every one of IDLE's key sets but never had a menu item
 * there either. The dialog is where both are written down.
 */
internal fun windowShortcuts(labels: AppText = UiText.current): List<ShortcutEntry> = buildList {
    val tabs = labels["shortcut.groupTabs"]
    val editor = labels["shortcut.groupEditor"]
    add(
        ShortcutEntry(
            tabs,
            keyText(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK)),
            labels["shortcut.nextTab"]
        )
    )
    add(
        ShortcutEntry(
            tabs,
            keyText(KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.CTRL_DOWN_MASK or InputEvent.SHIFT_DOWN_MASK)),
            labels["shortcut.previousTab"]
        )
    )
    for (slot in 1..9) {
        add(
            ShortcutEntry(
                tabs,
                keyText(KeyStroke.getKeyStroke(KeyEvent.VK_1 + slot - 1, InputEvent.CTRL_DOWN_MASK)),
                labels.format("shortcut.tabSlot", slot)
            )
        )
    }
    add(
        ShortcutEntry(
            editor,
            keyText(KeyStroke.getKeyStroke(KeyEvent.VK_L, menuShortcutMask)),
            labels["shortcut.centerLine"]
        )
    )
}

/**
 * The mask the editor binds with, read from the platform for the same reason [keyText] prints
 * Ctrl rather than the raw modifier bit: on macOS the binding is Command+L, and a reference
 * that said Ctrl+L there would be describing a key that does nothing.
 */
private val menuShortcutMask: Int
    get() = Toolkit.getDefaultToolkit().menuShortcutKeyMaskEx

/** The reference itself: a read-only table, because fifteen rows do not need a search box. */
internal fun shortcutTable(entries: List<ShortcutEntry>, labels: AppText = UiText.current): JTable {
    val headers = arrayOf(labels["shortcut.tableGroup"], labels["shortcut.tableKeys"], labels["shortcut.tableWhat"])
    val model = object : DefaultTableModel(headers, 0) {
        override fun isCellEditable(row: Int, column: Int): Boolean = false
    }
    entries.forEach { model.addRow(arrayOf(it.group, it.keys, it.what)) }
    return JTable(model).apply {
        setShowGrid(false)
        fillsViewportHeight = false
        rowHeight = 22
        tableHeader.reorderingAllowed = false
        columnModel.getColumn(0).preferredWidth = 70
        columnModel.getColumn(1).preferredWidth = 130
        columnModel.getColumn(2).preferredWidth = 240
        accessibleContext.accessibleName = labels["shortcut.title"]
    }
}

internal fun showShortcutReference(
    owner: Component,
    entries: List<ShortcutEntry>,
    labels: AppText = UiText.current
) {
    JOptionPane.showMessageDialog(
        owner,
        JScrollPane(shortcutTable(entries, labels)).apply { preferredSize = Dimension(440, 420) },
        labels["shortcut.title"],
        JOptionPane.INFORMATION_MESSAGE
    )
}
