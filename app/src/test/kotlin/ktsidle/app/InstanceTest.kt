package ktsidle.app

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class InstanceTest {

    @TempDir
    lateinit var home: File

    private fun claim(onCommand: (String) -> Unit = {}): Instance {
        val claimed = Instance.own(home, onCommand)
        assertTrue(claimed is Claim.Held, "expected to own the home, got $claimed")
        return (claimed as Claim.Held).instance
    }

    private fun lockFile(): File = File(Scratch.directory(home), Instance.LOCK_FILE)

    @Test
    fun `owning a home writes a note that names this process and its port`() {
        val holder = claim()

        val note = Instance.holder(home)
        assertNotNull(note, "a claimed home must leave a readable note")
        assertEquals(ProcessHandle.current().pid(), note?.pid)
        assertNotNull(note?.port, "the note carries the port the mailbox listens on")
        assertFalse(lockFile().length() == 0L, "the note is written into the lock file itself")

        holder.close()
    }

    @Test
    fun `a second claim from the same process is refused`() {
        val holder = claim()

        assertTrue(Instance.own(home) is Claim.Taken, "one home, one instance")

        holder.close()
    }

    @Test
    fun `the home can be claimed again once the instance closes`() {
        claim().close()

        val reclaimed = Instance.own(home)
        assertTrue(reclaimed is Claim.Held, "closing releases the lock for the next launch")
        (reclaimed as Claim.Held).instance.close()
    }

    @Test
    fun `a stale note without a listener is not a stale lock`() {
        Scratch.directory(home).mkdirs()
        lockFile().writeText("pid=999999\nport=1\nhost=gone\nsince=2026-12-06T09:00\n")

        assertFalse(Instance.handOver(home, Instance.RAISE), "nobody is listening on a dead port")
        val reclaimed = Instance.own(home)
        assertTrue(reclaimed is Claim.Held, "a crash leaves a receipt, not a claim")
        (reclaimed as Claim.Held).instance.close()
    }

    @Test
    fun `handing over fails when no instance holds the home`() {
        assertFalse(Instance.handOver(home, Instance.RAISE))
        assertNull(Instance.holder(home))
    }

    @Test
    fun `an open request reaches the holder with its path intact`() {
        val arrived = CountDownLatch(1)
        val received = AtomicReference<String>()
        val holder = claim { command ->
            received.set(command)
            arrived.countDown()
        }
        val script = File(home, "带 空格 的脚本.kts").apply { writeText("println(1)") }

        assertTrue(Instance.handOver(home, "${Instance.OPEN} ${script.absolutePath}"))
        assertTrue(arrived.await(5, TimeUnit.SECONDS), "the holder never saw the request")
        assertEquals("${Instance.OPEN} ${script.absolutePath}", received.get())

        holder.close()
    }

    @Test
    fun `a raise request needs no path and still comes through`() {
        val arrived = CountDownLatch(1)
        val holder = claim { arrived.countDown() }

        assertTrue(Instance.handOver(home, Instance.RAISE))
        assertTrue(arrived.await(5, TimeUnit.SECONDS), "bringing the window forward is a command too")

        holder.close()
    }

    @Test
    fun `an unknown command is answered but not acted on`() {
        val arrived = CountDownLatch(1)
        val holder = claim { arrived.countDown() }

        assertFalse(Instance.handOver(home, "DELETE EVERYTHING"), "only RAISE and OPEN are commands")
        assertFalse(arrived.await(300, TimeUnit.MILLISECONDS), "an unknown command must not reach the window")

        holder.close()
    }

    @Test
    fun `an open command carries the path back out unchanged`() {
        val path = File(home, "带 空格 的脚本.kts").absolutePath

        assertEquals(path, Instance.pathIn(Instance.openCommand(path)))
        assertNull(Instance.pathIn(Instance.RAISE), "a raise carries no path")
    }

    @Test
    fun `closing the instance stops its mailbox`() {
        val holder = claim()
        holder.close()

        assertFalse(Instance.handOver(home, Instance.RAISE), "a closed instance does not answer")
    }

    @Test
    fun `a longer note left by a crash is replaced, not appended to`() {
        Scratch.directory(home).mkdirs()
        val stale = buildString {
            repeat(30) { appendLine("pad$it=xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx") }
            appendLine("port=1")
        }
        lockFile().writeText(stale)

        val holder = claim()

        assertTrue(lockFile().length() < stale.length.toLong(), "the old tail must not survive")
        assertTrue(Instance.holder(home)?.port != 1, "a stale port from the tail must not be read back")

        holder.close()
    }

    @Test
    fun `discarding the scratch file keeps the lock file`() {
        val holder = claim()
        Scratch.write("val a = 1", home)
        Scratch.discard(Scratch.file(home))

        assertFalse(Scratch.file(home).exists(), "the scratch file is what cleanup removes")
        assertTrue(lockFile().isFile, "the lock file is not the scratch file's sibling to delete")
        assertTrue(Scratch.directory(home).isDirectory, "the directory stays because the lock lives in it")

        holder.close()
    }
}
