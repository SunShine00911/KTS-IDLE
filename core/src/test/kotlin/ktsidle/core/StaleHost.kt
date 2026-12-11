package ktsidle.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import ktsidle.core.protocol.Frames
import ktsidle.core.protocol.PROTOCOL_VERSION

/**
 * A child JVM that answers the handshake with the **previous** protocol version and then goes
 * away.
 *
 * This exists so the v7 bump (ADR-0050, ticket v6-01) can be tested for what it promises: a
 * parent carrying a new protocol refuses an old child *at the handshake*, so an upgraded
 * window never reaches a user as "completion stopped working" or, worse, as a desynced pipe
 * discovered on the first keypress. Reading a v6 `hello` and answering v7 would be accepted by
 * the wire format — the version number is the only thing that separates the two, and nothing
 * else in the frame changed, which is exactly why this needs its own test rather than an
 * incidental one.
 *
 * The 500 ms tail is for the parent, not for us: it must not find a closed pipe before it has
 * read the ack, or the failure being measured would be "通信中断" instead of the mismatch.
 */
fun main(args: Array<String>) {
    val portIndex = args.indexOf("--port")
    require(portIndex >= 0 && portIndex + 1 < args.size) { "--port is required" }
    val port = args[portIndex + 1].toInt()

    Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
        // Read the parent's hello first: a child that answers before reading would leave the
        // parent's write unanswered in the window, which is a different bug than this one.
        Frames.readHello(input)
        Frames.writeHelloAck(output, PROTOCOL_VERSION - 1)
        output.flush()
        Thread.sleep(500)
    }
}
