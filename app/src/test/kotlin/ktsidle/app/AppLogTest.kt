package ktsidle.app

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** ADR-0041: the one file a user can send when the window never appeared. */
class AppLogTest {

    @TempDir
    lateinit var home: File

    @AfterEach
    fun releaseLog() {
        // Windows refuses to delete a directory while the log handle is open.
        AppLog.close()
    }

    @Test
    fun `a reported failure lands in the log under the home`() {
        val log = AppLog.install(home, redirectStderr = false)
        assertNotNull(log, "the log has to be creatable in a writable home")

        AppLog.report("boom", IllegalStateException("kaboom"))

        val text = log!!.readText()
        assertTrue(text.contains("启动"), text)
        assertTrue(text.contains("boom: java.lang.IllegalStateException: kaboom"), text)
        assertTrue(text.contains("at ktsidle.app.AppLogTest"), "a failure needs its stack: $text")
    }
}
