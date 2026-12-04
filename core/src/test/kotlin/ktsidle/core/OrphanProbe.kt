package ktsidle.core

import java.io.File
import kotlin.system.exitProcess

/**
 * A parent whose execution process is genuinely stuck in an endless loop, waiting to be
 * force-killed.
 *
 * This exists so ticket 12's acceptance can be automated. The scenario in the ticket is "start
 * the GUI, run `while (true) {}`, kill the parent in Task Manager"; everything about that is
 * mechanical except the mouse, so this probe stands in for the GUI and `taskkill /F` stands in
 * for Task Manager (same API, same effect, no cleanup code runs either way).
 *
 * The heartbeat file matters more than it looks. An earlier version announced "the child
 * exists" as soon as the process appeared, and the child was then still in the handshake: the
 * kill made it read EOF and exit through the *second* defense, so the job-object run and the
 * control run were indistinguishable. The child now writes a timestamp to a file on every pass
 * of the loop, so the test can tell "still spinning" from "gone" without trusting a pid.
 */
fun main() {
    val heartbeat = File.createTempFile("ktsidle-spin", ".beat")
    heartbeat.deleteOnExit()
    heartbeat.delete()

    val session = ProcessSession()
    println("PROBE parent=${ProcessHandle.current().pid()}")
    println("PROBE heartbeat=${heartbeat.absolutePath}")
    System.out.flush()

    // Forward slashes so the path can be embedded in Kotlin source without escaping.
    val target = heartbeat.absolutePath.replace('\\', '/')
    val source = """
        val beat = java.io.File("${target}")
        while (true) {
            beat.writeText(System.currentTimeMillis().toString())
            Thread.sleep(20)
        }
    """.trimIndent()
    // ADR-0024: a run needs a real file, because `__FILE__` must point at it.
    val document = File.createTempFile("ktsidle-spin", ".kts")
    document.deleteOnExit()
    document.writeText(source)

    // A daemon thread: when the test kills us there is no cleanup, which is the point.
    Thread {
        val outcome = runCatching { session.executeScript(source, document.absolutePath, emptyList()) }
        println("PROBE outcome=" + outcome.fold(
            onSuccess = { "errors=${it.errors.map { e -> e.message }}" },
            onFailure = { it.toString() }
        ))
        System.out.flush()
    }.apply {
        isDaemon = true
        start()
    }

    val deadline = System.currentTimeMillis() + 120_000
    while (System.currentTimeMillis() < deadline) {
        if (heartbeat.exists() && heartbeat.length() > 0) {
            val children = ProcessHandle.current().descendants().filter { it.isAlive }.toList()
            val host = children.firstOrNull {
                it.info().commandLine().orElse("").contains("HostMainKt")
            } ?: children.firstOrNull()
            println("PROBE child=${host?.pid()}")
            System.out.flush()
            // Stay alive until the test kills us, burning a core through the child.
            while (true) Thread.sleep(1_000)
        }
        Thread.sleep(20)
    }
    println("PROBE failed=never-spun")
    System.out.flush()
    exitProcess(2)
}
