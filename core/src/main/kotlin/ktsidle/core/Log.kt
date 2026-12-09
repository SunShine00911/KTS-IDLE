package ktsidle.core

/**
 * Where the core says things that are not a script's output: a listener that threw, the
 * execution process's own stderr, a spawn that never answered.
 *
 * The default goes to stderr, which is enough from a console. The window tees stderr into
 * `~/.kts-idle/logs/app.log` at start-up, because the Windows launcher runs the application
 * with `start javaw` and discards it: without that file, "the child could not start" and
 * "nothing happened" look exactly the same (ADR-0041).
 *
 * A mutable global was considered and rejected: the session's sink is a constructor
 * parameter, so a test can capture it without changing behaviour for every other caller.
 */
object Log {

    /** Never throws: a broken log sink must not become the failure it was meant to report. */
    fun write(line: String) {
        runCatching { System.err.println(line) }
    }
}
