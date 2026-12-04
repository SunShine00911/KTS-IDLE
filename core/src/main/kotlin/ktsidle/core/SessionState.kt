package ktsidle.core

/**
 * Where the execution core is, in terms the window can show (ADR-0023, ticket 02).
 *
 * This is deliberately *not* "is the compiler working": [Busy] means a request is in
 * flight, because that is the only moment Stop has something to kill. A session that has
 * to warm the compiler up before its first request is [Starting] or [Restarting], so the
 * status bar can say so instead of looking frozen for four seconds.
 */
sealed interface SessionState {

    /** No execution process yet; the first request pays for the spawn and the warm-up. */
    data object Starting : SessionState

    /** Ready to accept a request. */
    data object Ready : SessionState

    /** A request is running. This is the only state in which Stop is meaningful. */
    data object Busy : SessionState

    /** Killing and replacing the execution process; the session state has been discarded. */
    data object Restarting : SessionState

    /** The core cannot be used and will not retry on its own; a manual restart clears it. */
    data class Unavailable(val reason: String) : SessionState
}

/** Pushed to the window so it never polls the session (ADR-0018 keeps work off the EDT). */
sealed interface SessionEvent {

    data class StateChanged(val state: SessionState) : SessionEvent

    /** A change the user must be told about, such as the execution process dying. */
    data class Notice(val message: String) : SessionEvent
}

/**
 * Thrown by a request that was in flight when [KtsSession.stop] replaced the process.
 *
 * It is an exception because there is no result to return: the script did not finish, and
 * its partial output belongs to a session that no longer exists. Callers must treat it as
 * "your answer was discarded", not as "the script failed" — the console has already been
 * told that the session was stopped.
 */
class SessionReplacedException(message: String) : IllegalStateException(message)

/** Thrown when the execution process died on its own (for example a script called `halt`). */
class SessionCrashedException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
