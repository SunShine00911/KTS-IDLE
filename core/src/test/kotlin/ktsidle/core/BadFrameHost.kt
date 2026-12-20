package ktsidle.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import ktsidle.core.protocol.EvalResponse
import ktsidle.core.protocol.Frames
import ktsidle.core.protocol.HostFrames
import ktsidle.core.protocol.PROTOCOL_VERSION
import ktsidle.core.protocol.ResponseStatus

/**
 * Answers the handshake and the warm-up correctly, then sends a child frame with an unknown
 * tag on the next request. Used to prove protocol errors other than an oversized frame are
 * not reported as "the result exceeded the frame limit".
 */
fun main(args: Array<String>) {
    val portIndex = args.indexOf("--port")
    require(portIndex >= 0 && portIndex + 1 < args.size) { "--port is required" }
    val port = args[portIndex + 1].toInt()
    Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
        Frames.readHello(input) ?: return
        Frames.writeHelloAck(output, PROTOCOL_VERSION)
        val warmUp = Frames.readRequest(input) ?: return
        HostFrames.writeResponse(
            output,
            EvalResponse(warmUp.requestId, ResponseStatus.Ok, "2", "kotlin.Int", emptyList())
        )
        Frames.readRequest(input) ?: return
        DataOutputStream(output).apply {
            writeInt(1)
            writeByte(0x7F)
            flush()
        }
        Thread.sleep(500)
    }
}
