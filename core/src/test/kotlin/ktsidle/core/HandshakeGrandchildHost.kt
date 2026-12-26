package ktsidle.core

import java.io.File
import java.net.InetAddress
import java.net.Socket

/**
 * A host that connects, starts a long-lived grandchild process, and never answers the hello.
 *
 * Used by the handshake-failure cleanup case: the parent's accept and hello read both time
 * out, and the failed connect must still terminate this child's process tree instead of
 * leaving the grandchild alive after the direct child is destroyed (ADR-0066).
 */
fun main(args: Array<String>) {
    if ("--sleeper" in args) {
        Thread.sleep(60_000)
        return
    }
    val portIndex = args.indexOf("--port")
    require(portIndex >= 0 && portIndex + 1 < args.size) { "--port is required" }
    val port = args[portIndex + 1].toInt()
    val socket = Socket(InetAddress.getLoopbackAddress(), port)
    val bin = if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) "java.exe" else "java"
    val java = File(File(System.getProperty("java.home"), "bin"), bin)
    val grandchild = ProcessBuilder(
        java.absolutePath,
        "-cp",
        System.getProperty("java.class.path"),
        "ktsidle.core.HandshakeGrandchildHostKt",
        "--sleeper"
    ).redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    println("GRANDCHILD=${grandchild.pid()}")
    System.out.flush()
    Thread.sleep(30_000)
    socket.close()
}
