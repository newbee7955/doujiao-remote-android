package com.doujiao.remote.account

import okio.buffer
import okio.source
import java.net.ServerSocket
import java.net.InetAddress

internal data class HttpReply(val status: Int, val json: String, val headers: String = "")
internal class LoopbackServer(private val reply: (String,String,String?,String) -> HttpReply) : AutoCloseable {
    private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort
    private val thread = kotlin.concurrent.thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket = try { server.accept() } catch (_: java.net.SocketException) { break }
            socket.use {
                val source = it.getInputStream().source().buffer()
                val (method, path) = source.readUtf8LineStrict().split(' ')
                val headers = mutableMapOf<String,String>()
                while (true) {
                    val line = source.readUtf8LineStrict()
                    if (line.isEmpty()) break
                    headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                }
                val result = reply(method, path, headers["authorization"], source.readUtf8(headers["content-length"]?.toLong() ?: 0))
                val bytes = result.json.toByteArray()
                val head = "HTTP/1.1 ${result.status} Reply\r\nConnection: close\r\n${result.headers}Content-Length: ${bytes.size}\r\n\r\n"
                it.getOutputStream().apply { write(head.toByteArray()); write(bytes); flush() }
            }
        }
    }
    override fun close() { server.close(); thread.join(2000) }
}
