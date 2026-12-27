package ktsidle.app

import ktsidle.core.ScriptDiagnostic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import javax.swing.SwingUtilities

/**
 * ADR-0042 / ADR-0066 / ADR-0073: the console's append queue — chunking a huge piece of
 * output without freezing the window, dropping queued pieces on clear, and putting a failed
 * write back at the front so the next drain continues in order.
 */
class ConsoleAppendQueueTest {

    private fun <T> onEdt(block: () -> T): T {
        if (SwingUtilities.isEventDispatchThread()) return block()
        var outcome: T? = null
        SwingUtilities.invokeAndWait { outcome = block() }
        @Suppress("UNCHECKED_CAST")
        return outcome as T
    }

    /**
     * The document is written in pieces, so the whole text only exists after the event queue
     * drains. Pumping it here is the same thing a repaint would do between pieces.
     *
     * Every read goes through the event thread. Reading the document from the test thread
     * while a chunk is being inserted is a race the test used to lose under a loaded suite
     * (one observed failure: the snapshot came back with the output followed by the gap's
     * padding). Reading on the EDT serialises the snapshot with the insert it is waiting for.
     */
    @Test
    fun `a large output is appended in pieces without losing any of it`() {
        val console = ConsoleView()
        val output = (1..20_000).joinToString("") { "line $it\n" }

        onEdt { console.appendOutput(output) }
        settle(console)

        // What is on screen is folded; what the console hands to copy is the whole thing.
        assertEquals(output, onEdt { console.fullText() })
        assertEquals(51, onEdt { console.text() }.count { it == '\n' })
    }

    @Test
    fun `a long notice is written in pieces and arrives whole`() {
        val console = ConsoleView()
        val text = (1..20_000).joinToString("") { "line $it\n" }

        onEdt { console.appendNotice(text) }
        var snapshot = ""
        val deadline = System.currentTimeMillis() + 15_000
        while (snapshot.length < text.length && System.currentTimeMillis() < deadline) {
            onEdt { snapshot = console.text() }
            Thread.sleep(2)
        }

        assertEquals(text, snapshot)
    }

    @Test
    fun `clearing drops pieces that are still queued`() {
        val console = ConsoleView()
        onEdt { console.appendOutput("x".repeat(200_000)) }
        onEdt { console.clear() }
        // Any queued piece would repaint the console the user just cleared.
        repeat(3) { onEdt { } }

        assertEquals("", console.text())
    }

    // ---- ADR-0073: a failed append returns to the front of the queue ----------

    @Test
    fun `a failed insert keeps the failed chunk and the queued one in order`() {
        val console = ConsoleView()
        onEdt { console.replaceDocumentForTest(FlakyDocument(failOnAttempt = 1)) }

        val failure = onEdt { runCatching { console.appendOutput("alpha\n") } }.exceptionOrNull()
        assertTrue(failure is IllegalStateException, "the failure must still reach the event thread log: $failure")
        onEdt { console.appendOutput("beta\n") }
        settle(console)

        assertEquals("alpha\nbeta\n", onEdt { console.text() }, "nothing lost, nothing duplicated, order kept")
    }

    @Test
    fun `a chunked notice that fails on its second piece resumes from the break`() {
        val console = ConsoleView()
        val document = FlakyDocument(failOnAttempt = 2)
        onEdt { console.replaceDocumentForTest(document) }
        val text = "a".repeat(32 * 1024) + "b".repeat(16) + "\n"

        onEdt { console.appendNotice(text) }
        val deadline = System.currentTimeMillis() + 5_000
        while (document.attempts < 2 && System.currentTimeMillis() < deadline) {
            onEdt { }
            Thread.sleep(2)
        }
        assertEquals(2, document.attempts, "the second piece should have been attempted and failed")

        onEdt { console.appendNotice("end\n") }
        val snapshot = onEdt { console.text() }

        assertEquals(text + "end\n", snapshot)
        assertEquals(32 * 1024, snapshot.count { it == 'a' }, "the first piece must not be written twice")
    }

    @Test
    fun `a streamed chunk that fails mid line resumes without repeating written lines`() {
        val console = ConsoleView()
        onEdt { console.replaceDocumentForTest(FlakyDocument(failOnAttempt = 2)) }

        val failure = onEdt { runCatching { console.appendOutput("alpha\nbeta\n") } }.exceptionOrNull()
        assertTrue(failure is IllegalStateException, "the second line's insert must reach the log: $failure")
        onEdt { console.appendOutput("gamma\n") }
        settle(console)

        assertEquals("alpha\nbeta\ngamma\n", onEdt { console.text() })
    }

    @Test
    fun `a diagnostic that fails between segments resumes from the next segment`() {
        val console = ConsoleView()
        onEdt { console.replaceDocumentForTest(FlakyDocument(failOnAttempt = 2)) }
        val diagnostic = ScriptDiagnostic("boom", path = "demo.kts", line = 3, column = 5)
        val line = DiagnosticText.render(diagnostic).single().text

        val failure = onEdt { runCatching { console.appendDiagnostic(diagnostic) } }.exceptionOrNull()
        assertTrue(failure is IllegalStateException, "the second segment's insert must reach the log: $failure")
        onEdt { console.appendNotice("end\n") }
        settle(console)

        assertEquals(line + "\nend\n", onEdt { console.text() })
    }

    private class FlakyDocument(private val failOnAttempt: Int) : javax.swing.text.DefaultStyledDocument() {
        var attempts = 0
        override fun insertString(offset: Int, text: String?, attributes: javax.swing.text.AttributeSet?) {
            attempts++
            if (attempts == failOnAttempt) error("document refuses the insert")
            super.insertString(offset, text, attributes)
        }
    }
}
