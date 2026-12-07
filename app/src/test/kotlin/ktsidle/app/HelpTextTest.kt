package ktsidle.app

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
}
