package ktsidle.core

import java.net.InetAddress
import java.net.Socket

/**
 * A child that connects to the parent's port and then never answers the hello.
 *
 * A misbehaving or replaced host can accept the connection and go quiet; the parent's
 * handshake read has to time out with the start-up budget instead of holding the session
 * lock forever.
 */
fun main(args: Array<String>) {
    val portIndex = args.indexOf("--port")
    require(portIndex >= 0 && portIndex + 1 < args.size) { "--port is required" }
    val port = args[portIndex + 1].toInt()
    Socket(InetAddress.getLoopbackAddress(), port).use {
        Thread.sleep(30_000)
    }
}
