package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * Ticket v4-06: both file dialogs start where the user last worked, and a remembered path
 * that no longer exists must not send the chooser somewhere invisible.
 */
class DialogDirectoriesTest {

    @TempDir
    lateinit var dir: File

    private fun folder(name: String): File = File(dir, name).apply { assert(mkdirs()) }

    @Test
    fun `the remembered directory wins over the document's own`() {
        val remembered = folder("remembered")
        val document = File(folder("elsewhere"), "a.kts")
        val directories = DialogDirectories(MemorySettings())
        directories.remember(File(remembered, "last.kts"))

        assertEquals(remembered.absolutePath, directories.start(document)?.absolutePath)
    }

    @Test
    fun `a remembered directory that vanished falls back to the document`() {
        val gone = folder("gone")
        val documents = folder("documents")
        val directories = DialogDirectories(MemorySettings())
        directories.remember(File(gone, "last.kts"))
        assert(gone.delete())

        assertEquals(documents.absolutePath, directories.start(File(documents, "a.kts"))?.absolutePath)
    }

    @Test
    fun `with nothing remembered and no document it starts at home`() {
        val home = folder("home")
        val directories = DialogDirectories(MemorySettings(), home = home)

        assertEquals(home.absolutePath, directories.start(null)?.absolutePath)
    }

    @Test
    fun `one slot serves open and save as`() {
        val work = folder("work")
        val settings = MemorySettings()
        DialogDirectories(settings).remember(File(work, "saved.kts"))

        // A second instance over the same store is what "survives a restart" means.
        assertEquals(work.absolutePath, DialogDirectories(settings).start(null)?.absolutePath)
    }

    @Test
    fun `remembering keeps the directory, not the file`() {
        val work = folder("work")
        val settings = MemorySettings()
        DialogDirectories(settings).remember(File(work, "saved.kts"))

        assertEquals(work.absolutePath, settings.get("dialogs/last-dir"))
    }
}
