package ktsidle.core

/**
 * The in-process implementation running the shared contract.
 *
 * It is a test double from here on: the application uses [ProcessSession] (ADR-0023), but
 * keeping this side green is what proves the contract is about the session, not about the
 * process boundary — and it is the cheap place to notice a Kotlin upgrade changing REPL
 * behaviour.
 */
class InProcessSessionTest : SessionContract {

    override val session: KtsSession = DefaultKtsSession()
}
