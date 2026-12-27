package ktsidle.app

import ktsidle.app.ui.AccessibleTree
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.Executors
import javax.accessibility.AccessibleRole
import javax.swing.JLabel
import javax.swing.SwingUtilities

/**
 * v13-03（ADR-0056）：查找在文件里的面板从 `JDialog` 拆出来之后，字段名、`labelFor`
 * 与结果列表名可以在无头环境下断言；搜索/取消的线程与行为留在面板里由窗口与既有检索用例覆盖。
 */
class FindInFilesPanelTest {

    @TempDir
    lateinit var dir: File

    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: T? = null
        SwingUtilities.invokeAndWait { outcome = block() }
        @Suppress("UNCHECKED_CAST")
        return outcome as T
    }

    @Test
    fun `re-seeding a reused window updates the fields without starting a worker`() {
        val first = FindInFilesWindow.FindInFilesRequest(dir, "*.kts", "needle")
        val panel = onEdt {
            FindInFilesPanel(first, SearchPreferences(MemorySettings()), {})
        }
        try {
            assertFalse(panel.hasSearchWorker(), "opening the dialog must not start a thread")

            val other = File(dir, "sub").apply { mkdirs() }
            val second = FindInFilesWindow.FindInFilesRequest(
                other, "*.txt", "other", caseSensitive = true, recurse = true
            )
            onEdt { panel.reseed(second) }

            assertEquals(other.absolutePath, panel.directory())
            assertEquals("*.txt", panel.glob())
            assertEquals("other", panel.query())
            assertFalse(panel.hasSearchWorker(), "re-seeding must not start a thread either")
        } finally {
            onEdt { panel.close() }
        }
    }

    @Test
    fun `fields carry accessible names and labels point at them`() {
        val (panel, tree) = onEdt {
            val created = FindInFilesPanel(
                FindInFilesWindow.FindInFilesRequest(dir, "*.kts", "needle"),
                SearchPreferences(MemorySettings()),
                {}
            )
            created to AccessibleTree(created)
        }
        try {
            val directory = tree.require(AccessibleRole.TEXT, "目录")
            assertEquals(dir.absolutePath, directory.text)
            assertSame(directory.component, (tree.require(AccessibleRole.LABEL, "目录：").component as JLabel).labelFor)

            val glob = tree.require(AccessibleRole.TEXT, "文件名")
            assertEquals("*.kts", glob.text)
            assertSame(glob.component, (tree.require(AccessibleRole.LABEL, "文件名：").component as JLabel).labelFor)

            val query = tree.require(AccessibleRole.TEXT, "查询")
            assertEquals("needle", query.text)
            assertSame(query.component, (tree.require(AccessibleRole.LABEL, "查询：").component as JLabel).labelFor)

            tree.require(AccessibleRole.LIST, "搜索结果")
            tree.require(AccessibleRole.PUSH_BUTTON, "搜索")
            tree.require(AccessibleRole.PUSH_BUTTON, "浏览…")
            for (box in listOf("区分大小写", "整词", "正则", "递归子目录")) {
                tree.require(AccessibleRole.CHECK_BOX, box)
            }
            assertNotNull(tree.all(AccessibleRole.LABEL).firstOrNull { it.name == " " }, "状态栏标签应在树里")
        } finally {
            onEdt { panel.close() }
        }
    }

    @Test
    fun `a rejected search worker resets the button and status and logs`() {
        val rejected = Executors.newSingleThreadExecutor().apply { shutdownNow() }
        val lines = mutableListOf<String>()
        val panel = onEdt {
            FindInFilesPanel(
                FindInFilesWindow.FindInFilesRequest(dir, "*.kts", "needle"),
                SearchPreferences(MemorySettings()),
                {},
                workerFactory = { rejected },
                log = { lines += it }
            )
        }
        try {
            onEdt { panel.searchButton.doClick() }

            assertTrue("搜索失败" in panel.status(), panel.status())
            assertEquals("搜索", panel.searchButton.text)
            assertTrue(lines.any { "[find] search could not be scheduled" in it }, lines.toString())
        } finally {
            onEdt { panel.close() }
        }
    }
}
