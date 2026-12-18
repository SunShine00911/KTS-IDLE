package ktsidle.app

import ktsidle.app.editor.LineNumberGutter
import ktsidle.app.ui.AccessibleNode
import ktsidle.app.ui.AccessibleTree
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import javax.accessibility.AccessibleRole
import javax.swing.JLabel
import javax.swing.JTextArea

/**
 * v13-02（ADR-0056）：主窗的无障碍语义。断言全部从无障碍树出发——按角色与无障碍名找控件，
 * 读 `AccessibleText` 的文本，不再靠面板的 `internal` 接缝；最后一条整链路用例完全经树触发。
 */
class AccessibilityTest : PanelFixture() {

    private fun treeOf(panel: KtsIdlePanel): AccessibleTree = onEdt { AccessibleTree(panel) }

    /** 需要非空无障碍名的角色；容器（面板、视窗、弹出菜单）不在此列。 */
    private fun interactiveRoles(): Set<AccessibleRole> = setOf(
        AccessibleRole.PUSH_BUTTON,
        AccessibleRole.TOGGLE_BUTTON,
        AccessibleRole.CHECK_BOX,
        AccessibleRole.RADIO_BUTTON,
        AccessibleRole.TEXT,
        AccessibleRole.COMBO_BOX,
        AccessibleRole.SPIN_BOX,
        AccessibleRole.MENU,
        AccessibleRole.MENU_ITEM,
        AccessibleRole.PAGE_TAB,
        AccessibleRole.PAGE_TAB_LIST,
        AccessibleRole.LIST,
        AccessibleRole.TABLE
    )

    /**
     * ADR-0056 的豁免：滚动条箭头按钮是 Swing 自建且无名可设的内部件，整棵 `SCROLL_BAR`
     * 子树不参与「都有名」断言。
     */
    private fun unnamed(nodes: List<AccessibleNode>, roles: Set<AccessibleRole>): List<AccessibleNode> =
        nodes.flatMap { node ->
            if (node.role == AccessibleRole.SCROLL_BAR) {
                emptyList()
            } else {
                val self = if (node.role in roles && node.name.isNullOrBlank()) listOf(node) else emptyList()
                self + unnamed(node.children, roles)
            }
        }

    @Test
    fun `every interactive control in the main window has an accessible name`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val tree = treeOf(panel)

        val missing = unnamed(tree.roots, interactiveRoles())

        assertTrue(
            missing.isEmpty(),
            "这些控件缺少无障碍名：\n" + missing.joinToString("\n") { "  " + it.describe() } + "\n---\n" + tree.describe()
        )
    }

    @Test
    fun `the tab strip is reachable by page title and close button, without the decorative mark`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        withFile(panel, "one.kts")
        onEdt { panel.newScript() }
        val tree = treeOf(panel)

        val tabs = tree.require(AccessibleRole.PAGE_TAB_LIST, "文档标签")
        assertTrue(tabs.children.isNotEmpty(), "标签页列表里应有页头")
        // The walker goes by component hierarchy, so a page shows up as its TabHeader:
        // the title label and the named close button. JTabbedPane's own AccessibleContext
        // still exposes the virtual PAGE_TAB children (with these titles) for screen readers.
        tree.require(AccessibleRole.LABEL, "one.kts")
        tree.require(AccessibleRole.LABEL, "未命名")
        tree.require(AccessibleRole.PUSH_BUTTON, "关闭 one.kts")
        tree.require(AccessibleRole.PUSH_BUTTON, "关闭 未命名")

        assertTrue(tree.all().none { it.component is LineNumberGutter }, "行号栏是装饰件，不该进树")
        val mark = panel.tabHeader(0)!!.sessionMark
        assertTrue(tree.all().none { it.component === mark }, "▲ 会话标记是装饰件，不该进树")
        assertNull(tree.all().firstOrNull { it.name == "▲" }, "树里不该有读作 ▲ 的节点")
    }

    @Test
    fun `text surfaces expose what they hold to the tree`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val source = "fun main() {\n    println(1)\n}\n"
        onEdt {
            panel.setScriptText(source)
            panel.currentTab().editor.placeCaret(2, 5)
        }
        val tree = treeOf(panel)

        assertEquals(source, tree.require(AccessibleRole.TEXT, "脚本编辑器").text)

        val context = tree.require(AccessibleRole.TEXT, "代码上下文")
        assertTrue(context.text.orEmpty().contains("fun main()"), "上下文条应可读到块头：${context.text}")

        assertNotNull(tree.find(AccessibleRole.TEXT, "控制台输出"), "控制台输出应可点名")
        val input = tree.require(AccessibleRole.TEXT, "REPL 输入")
        assertEquals("", input.text)

        onEdt { (input.component as JTextArea).text = "println(2)" }
        assertEquals("println(2)", treeOf(panel).require(AccessibleRole.TEXT, "REPL 输入").text)
    }

    @Test
    fun `the find bar enters the tree with its visibility and its labels point at the fields`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))

        val closed = treeOf(panel)
        assertNull(closed.find(AccessibleRole.TEXT, "查找内容"), "隐藏的查找条不该在树里")
        assertNull(closed.find(AccessibleRole.TEXT, "替换内容"), "隐藏的替换字段不该在树里")

        onEdt { panel.showFind(replacing = false) }
        val finding = treeOf(panel)
        val query = finding.require(AccessibleRole.TEXT, "查找内容")
        assertSame(
            query.component,
            (finding.require(AccessibleRole.LABEL, "查找").component as JLabel).labelFor,
            "「查找」标签应指向查找字段"
        )
        assertNull(finding.find(AccessibleRole.TEXT, "替换内容"), "替换行未展开时替换字段不该在树里")

        onEdt { panel.showFind(replacing = true) }
        val replacing = treeOf(panel)
        val replacement = replacing.require(AccessibleRole.TEXT, "替换内容")
        assertSame(
            replacement.component,
            (replacing.require(AccessibleRole.LABEL, "替换为").component as JLabel).labelFor,
            "「替换为」标签应指向替换字段"
        )
    }

    @Test
    fun `menus and toolbar buttons are found by name`() {
        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val tree = treeOf(panel)
        // The menu bar lives on the window, not inside the panel; in tests it is walked as
        // its own root.
        val menuTree = onEdt { AccessibleTree(panel.menuBar) }

        for (menu in listOf("文件", "编辑", "格式", "视图", "运行", "帮助")) {
            menuTree.require(AccessibleRole.MENU, menu)
        }
        menuTree.require(AccessibleRole.MENU_ITEM, "打开…")
        menuTree.require(AccessibleRole.MENU_ITEM, "查找…")
        menuTree.require(AccessibleRole.MENU_ITEM, "重置会话")

        for (button in listOf("运行脚本", "检查（只编译）", "停止并重置会话", "发送到 REPL", "重置会话")) {
            tree.require(AccessibleRole.PUSH_BUTTON, button)
        }
    }

    @Test
    fun `the completion list and the shortcut table carry names`() {
        val list = onEdt {
            completionList(javax.swing.DefaultListModel<String>().apply { addElement("alpha") })
        }
        val listNode = onEdt { AccessibleTree(list) }.require(AccessibleRole.LIST, "补全候选")
        assertEquals("补全候选", listNode.name)

        val panel = KtsIdlePanel(session(), direct, documentIo = DocumentIo(direct))
        val table = onEdt { shortcutTable(menuShortcuts(panel.menuBar)) }
        val tableNode = onEdt { AccessibleTree(table) }.require(AccessibleRole.TABLE, "快捷键")
        assertEquals("快捷键", tableNode.name)
    }

    @Test
    fun `the run button and the console can be driven entirely through the tree`() {
        val panel = KtsIdlePanel(session(stdout = "HELLO FROM TREE\n"), direct, documentIo = DocumentIo(direct))
        onEdt { panel.loadScript(File(dir, "tree.kts").apply { writeText("println(1)") }) }
        val tree = treeOf(panel)

        assertTrue(tree.require(AccessibleRole.PUSH_BUTTON, "运行脚本").invoke(), "应按无障碍动作触发运行")
        drainEdt()
        drainEdt()

        val console = treeOf(panel).require(AccessibleRole.TEXT, "控制台输出").text.orEmpty()
        assertTrue(console.contains("HELLO FROM TREE"), "控制台输出应可经 AccessibleText 读到，实际：$console")
    }
}
