package ktsidle.app

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Ticket 41: the offline help document. The shortcut table is generated from the same
 * entries the reference dialog reads off the menu bar, so what is tested here is that the
 * data survives the trip into HTML — not a hand-kept copy of the keys.
 */
class HelpTextTest {

    private val entries = listOf(
        ShortcutEntry("编辑", "Ctrl+F3", "查找选中文本"),
        ShortcutEntry("运行", "F5", "运行脚本")
    )

    private fun html() = HelpText.html(entries, About.version)

    @Test
    fun `the three sections a lost reader needs are all there`() {
        val document = html()

        assertTrue("三步跑起来" in document, document.take(400))
        assertTrue("快捷键" in document, document.take(400))
        assertTrue("已知限制" in document, document.take(400))
    }

    @Test
    fun `every shortcut row reaches the document`() {
        val document = html()

        entries.forEach { entry ->
            assertTrue(entry.group in document && entry.keys in document, "missing row ${entry.keys}")
            assertTrue(entry.what in document, "missing action ${entry.what}")
        }
    }

    /** Swing's renderer parses HTML: a raw `<` in a label would silently eat the rest. */
    @Test
    fun `markup in a label is escaped instead of breaking the document`() {
        val document = HelpText.html(listOf(ShortcutEntry("编辑", "Ctrl+<F3>", "a & b")), "1")

        assertTrue("&lt;F3&gt;" in document, document)
        assertTrue("a &amp; b" in document, document)
    }

    @Test
    fun `the version is shown so the document matches the copy it came from`() {
        assertTrue(About.version in html())
    }

    /**
     * Ticket v4-03: the help was written for 0.1 and kept teaching it after 0.2 replaced the
     * execution model — a document that lies is worse than one that stays silent. These
     * assertions are on facts, not sentences, so re-wording does not turn them red.
     */
    @Test
    fun `the limits describe this version, not the previous one`() {
        val document = html()

        listOf("整块", "先要文件名", "一次性给完").forEach { stale ->
            assertFalse(stale in document, "the help still claims 「$stale」")
        }
        assertTrue("边跑边显示" in document, "streaming output has to be said out loud")
        assertTrue("已折叠" in document, "folding is the first thing a reader will notice")
        assertTrue("Esc" in document, "running stdin is only discoverable if it is written down")
        assertTrue("脚本所在目录" in document, "saved scripts must resolve relative paths beside the document")
        assertTrue("启动器" in document, "untitled documents still resolve against the launcher directory")
        assertFalse("不是脚本目录" in document, "the help still claims relative paths ignore the script directory")
    }

    /** The console menu is described here because the offline help is the only offline map. */
    @Test
    fun `the console menu is named with what it actually offers`() {
        val document = html()

        listOf("复制选中", "转到", "压缩连续空行", "另存为").forEach {
            assertTrue(it in document, "the help does not mention 「$it」")
        }
    }
}
