package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ScriptFilesTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `writes and reads utf-8 scripts`() {
        val file = File(dir, "demo.kts")
        val source = "// 中文注释\nprintln(\"你好，KTS\")"

        ScriptFiles.write(file, source)

        assertEquals(source, ScriptFiles.read(file))
    }

    @Test
    fun `adds the kts extension only when the name has none`() {
        assertEquals(File(dir, "demo.kts"), ScriptFiles.withKtsExtension(File(dir, "demo")))
        assertEquals(File(dir, "demo.kts"), ScriptFiles.withKtsExtension(File(dir, "demo.kts")))
        assertEquals(File(dir, "notes.txt"), ScriptFiles.withKtsExtension(File(dir, "notes.txt")))
    }

    @Test
    fun `title shows the file name and the unsaved marker`() {
        assertEquals("未命名 — KTS IDLE", ScriptFiles.title(null, dirty = false))
        assertEquals("demo.kts — KTS IDLE", ScriptFiles.title(File("demo.kts"), dirty = false))
        assertEquals("* demo.kts — KTS IDLE", ScriptFiles.title(File("demo.kts"), dirty = true))
    }
}
