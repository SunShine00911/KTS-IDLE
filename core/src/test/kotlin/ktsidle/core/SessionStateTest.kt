package ktsidle.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

/**
 * ADR-0039: two colds, two states. A session that has never been asked for anything is
 * `NotStarted`; `Starting` means a child is being spawned right now. The window's status bar
 * used to report the four-second warm-up from the moment it opened, for a spawn that ADR-0024
 * says will not happen until a document is bound to disk.
 */
class SessionStateTest {

    @Test
    fun `a fresh session has not started anything`() {
        val session = ProcessSession()
        try {
            assertEquals(SessionState.NotStarted, session.state)
        } finally {
            session.close()
        }
    }

    /**
     * Nothing may be announced at construction: a `StateChanged` here would put "starting"
     * on screen before the user has done anything, which is the bug this test guards.
     */
    @Test
    fun `constructing a session announces nothing`() {
        val events = mutableListOf<SessionEvent>()
        val session = ProcessSession()
        try {
            session.addListener { events += it }
            assertFalse(events.any { it is SessionEvent.StateChanged }, "unexpected events: $events")
        } finally {
            session.close()
        }
    }
}
