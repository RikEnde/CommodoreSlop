// SPDX-FileCopyrightText: 2026 The Elkslop contributors
// SPDX-FileCopyrightText: 2026 The C64slop contributors
// SPDX-License-Identifier: BSD-3-Clause

package c64slop.dap

import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Waits for an editor on [port] (0 for any free one) and lets it debug the
 * machine of [host], one editor at a time, over the Debug Adapter Protocol.
 * It listens on this computer only.
 */
class DapServer(port: Int, private val host: DapHost) : AutoCloseable {
    private val listener = ServerSocket(port, 1, InetAddress.getByName("127.0.0.1"))
    @Volatile private var client: Socket? = null

    val port: Int get() = listener.localPort

    fun start() {
        thread(name = "dap-server", isDaemon = true) {
            while (!listener.isClosed) {
                val socket = try {
                    listener.accept()
                } catch (e: IOException) {
                    break
                }
                client = socket
                try {
                    socket.use(::serve)
                } catch (e: IOException) {
                    // The editor went away; wait for the next.
                }
            }
        }
    }

    private fun serve(socket: Socket) {
        socket.tcpNoDelay = true
        val output = socket.getOutputStream()
        val session = DapSession(host) { message ->
            val body = Json.write(message).encodeToByteArray()
            output.write("Content-Length: ${body.size}\r\n\r\n".encodeToByteArray() + body)
            output.flush()
        }
        session.use {
            val input = BufferedInputStream(socket.getInputStream())
            while (true) {
                val message = try {
                    Json.parse((readMessage(input) ?: return).decodeToString())
                } catch (e: IllegalArgumentException) {
                    System.err.println("Closing the debugger connection: ${e.message}")
                    return
                }
                session.receive(message as? Map<*, *> ?: return)
            }
        }
    }

    override fun close() {
        listener.close()
        client?.close()
    }

    internal companion object {
        private const val MAX_MESSAGE = 16 shl 20
        private const val MAX_HEADER = 1024

        /**
         * One message's body, or null at the end of [input]. Any header but the
         * protocol's own is refused, so a web page can't send a message inside
         * an HTTP request to this port.
         */
        fun readMessage(input: java.io.InputStream): ByteArray? {
            var length = -1
            while (true) {
                val line = StringBuilder()
                while (true) {
                    val c = input.read()
                    if (c < 0) return null
                    if (c == '\n'.code) break
                    require(line.length < MAX_HEADER) { "A header is too long" }
                    line.append(c.toChar())
                }
                val header = line.toString().trimEnd('\r')
                if (header.isEmpty()) break
                val name = header.substringBefore(':').trim().lowercase()
                require(name == "content-length" || name == "content-type") { "Not a Debug Adapter Protocol message" }
                if (name == "content-length") length = header.substringAfter(':').trim().toIntOrNull() ?: -1
            }
            require(length in 0..MAX_MESSAGE) { "Bad Content-Length" }
            val body = input.readNBytes(length)
            return body.takeIf { it.size == length }
        }
    }
}
