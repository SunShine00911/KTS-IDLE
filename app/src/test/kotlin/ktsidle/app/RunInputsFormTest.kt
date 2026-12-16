package ktsidle.app

import ktsidle.app.ui.AccessibleTree
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test
import javax.accessibility.AccessibleRole
import javax.swing.JLabel
import javax.swing.SwingUtilities

/**
 * v13-03（ADR-0056）：运行输入表单的字段名与 `labelFor`，以及从对话框拆出来之后原有的
 * 参数计数行为没有丢。
 */
class RunInputsFormTest {

    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: T? = null
        SwingUtilities.invokeAndWait { outcome = block() }
        @Suppress("UNCHECKED_CAST")
        return outcome as T
    }

    @Test
    fun `fields carry accessible names and their labels point at them`() {
        val (form, tree) = onEdt {
            val created = RunInputsForm("a", "3\n1 2 3\n")
            created to AccessibleTree(created)
        }

        val arguments = tree.require(AccessibleRole.TEXT, "运行参数")
        assertEquals("a", arguments.text)
        val stdin = tree.require(AccessibleRole.TEXT, "标准输入")
        assertEquals("3\n1 2 3\n", stdin.text)

        assertSame(
            arguments.component,
            (tree.require(AccessibleRole.LABEL, "运行参数").component as JLabel).labelFor
        )
        assertSame(
            stdin.component,
            (tree.require(AccessibleRole.LABEL, "标准输入：脚本的 System.in，按原样送去；留空则脚本立即读到文件结束").component as JLabel).labelFor
        )
        assertEquals("将发出 1 个参数：'a'", form.argumentCountText())
    }

    @Test
    fun `the argument count follows edits and reads back both values`() {
        val form = onEdt { RunInputsForm("", "") }

        assertEquals("将发出 0 个参数", form.argumentCountText())

        onEdt { form.argumentFieldView().text = "--flag x" }
        assertEquals("将发出 2 个参数：'--flag' | 'x'", form.argumentCountText())
        assertEquals("--flag x", form.arguments())
        assertEquals("", form.standardInput())
    }
}
