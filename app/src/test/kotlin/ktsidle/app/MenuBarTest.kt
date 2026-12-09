package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executor
import javax.swing.Action
import javax.swing.JComponent
import javax.swing.JMenu
import javax.swing.JMenuBar
import javax.swing.JMenuItem
import javax.swing.KeyStroke
import java.awt.event.ActionEvent
import java.awt.event.KeyEvent
import java.nio.file.Files

/**
 * The menu bar is the app's second face after the editor, and it fails quietly: a menu item
 * built from a null action renders as an empty row that swallows nothing and explains nothing
 * (ADR-0031). These tests read the structure instead of trusting the eye.
 */
class MenuBarTest {

    private val direct = Executor { it.run() }

    private fun panel() = KtsIdlePanel(FakeSession(), direct)

    private fun menus(bar: JMenuBar): List<JMenu> = (0 until bar.menuCount).map { bar.getMenu(it) }

    private fun items(menu: JMenu): List<JMenuItem> =
        (0 until menu.menuComponentCount).mapNotNull { menu.getMenuComponent(it) as? JMenuItem }

    /** ADR-0043: zoom must be reachable without a wheel, and undoable without restarting. */
    @Test
    fun `format offers zoom in out and reset`() {
        val format = menus(panel().menuBar).first { it.text == "格式" }
        val zoom = items(format).filter { it.text?.endsWith("字号") == true }
            .associate { it.text to it.accelerator?.let(::keyText) }

        assertEquals(
            mapOf("放大字号" to "Ctrl+=", "缩小字号" to "Ctrl+-", "重置字号" to "Ctrl+0"),
            zoom
        )
    }

    @Test
    fun `no menu item is blank`() {
        val blank = menus(panel().menuBar).flatMap { menu ->
            items(menu).filter { it.text.isNullOrBlank() }.map { "${menu.text} / 「${it.text}」" }
        }

        assertTrue(blank.isEmpty(), "menu items with no label: $blank")
    }

    @Test
    fun `the tab menu is gone, the five real menus are in place`() {
        assertEquals(listOf("文件", "编辑", "格式", "运行", "帮助"), menus(panel().menuBar).map { it.text })
    }

    @Test
    fun `tab switching keeps its shortcuts without a menu`() {
        val panel = panel()
        // Two documents, but the first one has a name: since ADR-0033 New no longer stacks a
        // second blank page on top of a blank page.
        panel.loadScript(Files.createTempFile("kts-tab", ".kts").toFile().apply { deleteOnExit() })
        panel.newScript()
        assertEquals(1, panel.selectedTabIndex())

        press(panel, KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.CTRL_DOWN_MASK))
        assertEquals(0, panel.selectedTabIndex(), "Ctrl+Tab did not go to the next tab")

        press(
            panel,
            KeyStroke.getKeyStroke(KeyEvent.VK_TAB, KeyEvent.CTRL_DOWN_MASK or KeyEvent.SHIFT_DOWN_MASK)
        )
        assertEquals(1, panel.selectedTabIndex(), "Ctrl+Shift+Tab did not go back")

        press(panel, KeyStroke.getKeyStroke(KeyEvent.VK_1, KeyEvent.CTRL_DOWN_MASK))
        assertEquals(0, panel.selectedTabIndex(), "Ctrl+1 did not select the first tab")
    }

    @Test
    fun `every tab slot is bound, not just the first`() {
        val panel = panel()

        for (slot in 1..9) {
            val key = KeyStroke.getKeyStroke(KeyEvent.VK_1 + slot - 1, KeyEvent.CTRL_DOWN_MASK)
            assertNotNull(windowBinding(panel, key), "tab $slot has no shortcut")
        }
    }

    @Test
    fun `help offers the shortcut reference`() {
        val help = menus(panel().menuBar).first { it.text == "帮助" }
        val entry = items(help).firstOrNull { it.text == "快捷键…" }

        assertNotNull(entry, "the Help menu does not link the shortcut reference: ${items(help).map { it.text }}")
        assertTrue(
            entry!!.accelerator.toString().contains("F1"),
            "the reference should be reachable without the mouse: ${entry.accelerator}"
        )
    }

    /** Ticket 41: the manual is inside the window, and About answers "which version". */
    @Test
    fun `help offers an offline manual and an about box`() {
        val help = menus(panel().menuBar).first { it.text == "帮助" }
        val labels = items(help).map { it.text }

        assertTrue("使用说明" in labels, labels.toString())
        assertTrue("关于 KTS IDLE" in labels, labels.toString())
    }

    /** Ticket 39: the key that turns a selection into a search. */
    @Test
    fun `ctrl-f3 searches the selection`() {
        val edit = menus(panel().menuBar).first { it.text == "编辑" }
        val entry = items(edit).firstOrNull { it.text == "查找选中文本" }

        assertNotNull(entry, "the Edit menu has no find-selection entry: ${items(edit).map { it.text }}")
        assertEquals(
            keyText(KeyStroke.getKeyStroke(KeyEvent.VK_F3, KeyEvent.CTRL_DOWN_MASK)),
            keyText(entry!!.accelerator!!)
        )
    }

    /** Ticket 45: Alt+/ recycles the buffer's own words — the one completion-adjacent key. */
    @Test
    fun `edit offers expand word on alt slash`() {
        val edit = menus(panel().menuBar).first { it.text == "编辑" }
        val entry = items(edit).firstOrNull { it.text == "展开词" }

        assertNotNull(entry, "the Edit menu has no expand-word entry: ${items(edit).map { it.text }}")
        assertEquals(
            keyText(KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, java.awt.event.InputEvent.ALT_DOWN_MASK)),
            keyText(entry!!.accelerator!!)
        )
    }

    @Test
    fun `the reference lists every accelerator the menus carry`() {
        val panel = panel()
        val documented = panel.shortcutEntries().map { it.keys }

        val bound = menus(panel.menuBar).flatMap { menu ->
            items(menu).mapNotNull { it.accelerator }
        }.map(::keyText)

        assertTrue(documented.containsAll(bound), "undocumented menu keys: ${bound - documented.toSet()}")
    }

    @Test
    fun `the reference also covers the tab keys, which no menu holds any more`() {
        val keys = panel().shortcutEntries().map { it.keys }

        assertTrue("Ctrl+Tab" in keys, keys.toString())
        assertTrue("Ctrl+Shift+Tab" in keys, keys.toString())
        assertTrue("Ctrl+1" in keys, keys.toString())
    }

    @Test
    fun `no key is asked to do two things`() {
        val duplicated = panel().shortcutEntries().groupBy { it.keys }.filterValues { it.size > 1 }.map { it.key }

        assertTrue(duplicated.isEmpty(), "the reference promises one key twice: $duplicated")
    }

    @Test
    fun `every row says what it does`() {
        val vague = panel().shortcutEntries().filter { it.keys.isBlank() || it.what.isBlank() || it.group.isBlank() }

        assertTrue(vague.isEmpty(), "incomplete rows: $vague")
    }

    @Test
    fun `opening the reference hands the rows to the dialog`() {
        val panel = panel()
        var shown: List<ShortcutEntry>? = null
        panel.displayShortcuts = { shown = it }

        panel.openShortcuts()

        val entries = shown ?: error("the dialog was never asked to show anything")
        assertTrue(entries.any { it.keys == "Ctrl+W" && it.what == "关闭标签" }, entries.toString())
        assertTrue(entries.any { it.keys == "F5" }, entries.toString())
    }

    @Test
    fun `the reference table shows a row per entry and takes no edits`() {
        val entries = panel().shortcutEntries()
        val table = shortcutTable(entries)

        assertEquals(entries.size, table.rowCount)
        assertEquals(false, table.model.isCellEditable(0, 1), "a reference that can be typed into is a lie")
        assertEquals(3, table.columnCount)
    }

    @Test
    fun `accelerators read the way the keycaps do`() {
        assertEquals("F5", keyText(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0)))
        assertEquals("Ctrl+F5", keyText(KeyStroke.getKeyStroke(KeyEvent.VK_F5, KeyEvent.CTRL_DOWN_MASK)))
        assertEquals(
            "Ctrl+Shift+F5",
            keyText(KeyStroke.getKeyStroke(KeyEvent.VK_F5, KeyEvent.CTRL_DOWN_MASK or KeyEvent.SHIFT_DOWN_MASK))
        )
        assertEquals("Ctrl+/", keyText(KeyStroke.getKeyStroke(KeyEvent.VK_SLASH, KeyEvent.CTRL_DOWN_MASK)))
        assertEquals("Ctrl+1", keyText(KeyStroke.getKeyStroke(KeyEvent.VK_1, KeyEvent.CTRL_DOWN_MASK)))
    }

    private fun windowBinding(panel: KtsIdlePanel, key: KeyStroke): Any? =
        panel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(key)

    private fun press(panel: KtsIdlePanel, key: KeyStroke) {
        val name = windowBinding(panel, key)?.toString() ?: error("nothing is bound to $key")
        panel.actionMap.get(name)?.actionPerformed(ActionEvent(panel, ActionEvent.ACTION_PERFORMED, name))
            ?: error("$key is bound to $name but no action answers to it")
    }

    private val JMenuItem.accelerator: KeyStroke?
        get() = action?.getValue(Action.ACCELERATOR_KEY) as? KeyStroke
}
