package ktsidle.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.Component
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.JTextField
import javax.swing.JTextPane
import javax.swing.SwingUtilities

/**
 * v13-01：测试助手本身。合成面板钉住四条规则——属性读 `AccessibleContext`、
 * 不可见子树缺席、无 context 组件被跳过但子组件上提、文本走 `AccessibleText`、动作真能触发。
 */
class AccessibleTreeTest {

    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: T? = null
        SwingUtilities.invokeAndWait { outcome = block() }
        @Suppress("UNCHECKED_CAST")
        return outcome as T
    }

    @Test
    fun `controls are found by role and accessible name`() {
        val tree = onEdt {
            val panel = JPanel()
            panel.add(JButton("保存").apply { accessibleContext.accessibleName = "保存脚本" })
            panel.add(JTextField(8).apply { accessibleContext.accessibleName = "查找内容" })
            panel.add(JCheckBox("整词"))
            AccessibleTree(panel)
        }

        assertEquals("保存脚本", tree.find(AccessibleRole.PUSH_BUTTON, "保存脚本")?.name)
        assertEquals("查找内容", tree.find(AccessibleRole.TEXT, "查找内容")?.name)
        assertEquals("整词", tree.find(AccessibleRole.CHECK_BOX, "整词")?.name)
        assertNull(tree.find(AccessibleRole.TEXT, "保存脚本"), "角色不匹配就不该命中")
    }

    @Test
    fun `an invisible subtree is absent until it becomes visible`() {
        val (panel, hidden) = onEdt {
            val button = JButton("隐藏")
            val wrapper = JPanel().apply {
                add(button)
                isVisible = false
            }
            JPanel().apply { add(wrapper) } to wrapper
        }

        assertNull(AccessibleTree(panel).find(AccessibleRole.PUSH_BUTTON, "隐藏"))
        onEdt { hidden.isVisible = true }
        assertNotNull(AccessibleTree(panel).find(AccessibleRole.PUSH_BUTTON, "隐藏"))
    }

    @Test
    fun `a component without an accessible context is skipped but its children are lifted`() {
        val (panel, skipped) = onEdt {
            val decorative = object : JLabel("▲") {
                override fun getAccessibleContext(): AccessibleContext? = null
            }
            val raw = object : JComponent() {}
            val wrapper = object : JPanel() {
                override fun getAccessibleContext(): AccessibleContext? = null
            }.apply { add(JButton("继续")) }
            JPanel().apply {
                add(decorative)
                add(raw)
                add(wrapper)
            } to listOf<Component>(decorative, raw, wrapper)
        }
        val tree = onEdt { AccessibleTree(panel) }

        assertTrue(tree.all().none { node -> skipped.any { it === node.component } }, "无 context 的组件不该在树里：\n${tree.describe()}")
        assertNotNull(tree.find(AccessibleRole.PUSH_BUTTON, "继续"), "无 context 容器里的按钮应上提：\n${tree.describe()}")
    }

    @Test
    fun `text components expose their whole text through AccessibleText`() {
        val tree = onEdt {
            val area = JTextArea("hello\nworld").apply { accessibleContext.accessibleName = "多行" }
            val pane = JTextPane().apply {
                text = "val answer = 42"
                accessibleContext.accessibleName = "编辑器"
            }
            val empty = JTextArea().apply { accessibleContext.accessibleName = "空" }
            JPanel().apply {
                add(area)
                add(pane)
                add(empty)
                add(JButton("按钮"))
            }.let(::AccessibleTree)
        }

        assertEquals("hello\nworld", tree.require(AccessibleRole.TEXT, "多行").text)
        assertEquals("val answer = 42", tree.require(AccessibleRole.TEXT, "编辑器").text)
        assertEquals("", tree.require(AccessibleRole.TEXT, "空").text)
        assertNull(tree.all().first { it.component is JPanel }.text, "非文本容器没有文本")
    }

    @Test
    fun `invoke triggers button actions and boxes toggle like a click`() {
        val (panel, clicks) = onEdt {
            val fired = mutableListOf<String>()
            val run = JButton("运行脚本").apply { addActionListener { fired += "run" } }
            val box = JCheckBox("整词")
            JPanel().apply {
                add(run)
                add(box)
            } to fired
        }
        val tree = onEdt { AccessibleTree(panel) }

        val run = tree.require(AccessibleRole.PUSH_BUTTON, "运行脚本")
        assertTrue(run.actions.isNotEmpty(), "按钮应带可访问动作描述")
        assertTrue(run.invoke())
        assertEquals(listOf("run"), clicks)

        val box = tree.require(AccessibleRole.CHECK_BOX, "整词")
        assertTrue(box.invoke())
        assertTrue((box.component as JCheckBox).isSelected, "可访问动作应与点击同义")
    }

    @Test
    fun `an unknown name reports what the tree does contain`() {
        val tree = onEdt {
            AccessibleTree(JPanel().apply { add(JButton("只有这个")) })
        }

        val failure = runCatching { tree.require(AccessibleRole.PUSH_BUTTON, "没有的") }.exceptionOrNull()
        assertTrue(failure is AssertionError, "missing node must fail as an assertion, was $failure")
        val message = failure?.message.orEmpty()
        assertTrue(message.contains("只有这个"), message)
        assertTrue(message.contains(AccessibleRole.PUSH_BUTTON.toString()), message)
        assertEquals(1, tree.all(AccessibleRole.PUSH_BUTTON).size)
    }
}
