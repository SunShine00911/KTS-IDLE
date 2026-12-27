package ktsidle.core

import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import ktsidle.core.protocol.FrameTruncatedException
import ktsidle.core.protocol.ProtocolException

/** Protocol errors other than a frame over the size cap must not claim the frame was too big. */
@Tag("process")
class ProtocolErrorNoticeTest {

    @Test
    fun `an unknown child frame is reported as a protocol error, not an oversized result`() {
        val session = ProcessSession(mainClass = "ktsidle.core.BadFrameHostKt")
        val notices = CopyOnWriteArrayList<String>()
        session.addListener { event -> if (event is SessionEvent.Notice) notices += event.message }
        try {
            session.start()
            val failure = assertThrows(SessionCrashedException::class.java) {
                session.executeScript("1 + 1", File(System.getProperty("java.io.tmpdir"), "ktsidle-badframe.kts").absolutePath)
            }
            val message = failure.message.orEmpty()

            assertTrue("协议" in message, "the failure must name the protocol: $message")
            assertFalse("单帧上限" in message, "an unknown frame type is not an oversized result: $message")
            assertTrue(failure.cause is ProtocolException, "cause: ${failure.cause}")
            assertTrue(notices.any { "协议" in it && "单帧上限" !in it }, "notices: $notices")
        } finally {
            session.close()
        }
    }

    /** ADR-0073: closing 2 bytes into a length prefix is a truncated frame, not an exit. */
    @Test
    fun `a frame truncated inside its length prefix is reported as truncated`() {
        val session = ProcessSession(mainClass = "ktsidle.core.TruncatedFrameHostKt")
        val notices = CopyOnWriteArrayList<String>()
        session.addListener { event -> if (event is SessionEvent.Notice) notices += event.message }
        try {
            session.start()
            val failure = assertThrows(SessionCrashedException::class.java) {
                session.executeScript(
                    "1 + 1",
                    File(System.getProperty("java.io.tmpdir"), "ktsidle-truncated.kts").absolutePath
                )
            }
            val message = failure.message.orEmpty()

            assertTrue("截断" in message, "the failure must name the truncation: $message")
            assertFalse("已退出" in message, "a peer that closed mid-frame is not a clean exit: $message")
            assertTrue(failure.cause is FrameTruncatedException, "cause: ${failure.cause}")
            assertTrue(notices.any { "截断" in it && "已退出" !in it }, "notices: $notices")
        } finally {
            session.close()
        }
    }
}
