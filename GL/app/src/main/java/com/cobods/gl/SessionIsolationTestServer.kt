package com.cobods.gl

import android.content.res.AssetManager
import java.io.BufferedReader
import java.io.Closeable
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Serves the test page on localhost, a secure context for Service Worker APIs. */
class SessionIsolationTestServer(private val assets: AssetManager) : Closeable {
    @Volatile private var running = true
    private val server = ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1"))
    private val worker = thread(name = "gl-isolation-http", isDaemon = true) {
        while (running) {
            try {
                val socket = server.accept()
                thread(name = "gl-isolation-client", isDaemon = true) { handle(socket) }
            } catch (_: Exception) {
                if (running) continue
            }
        }
    }

    fun start(): String = "http://127.0.0.1:${server.localPort}/"

    private fun handle(socket: Socket) {
        socket.use { client ->
            try {
                val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
                val request = reader.readLine() ?: return
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                }
                val path = request.split(" ").getOrNull(1)?.substringBefore("?") ?: "/"
                val asset = when (path) {
                    "/", "/index.html" -> "session-isolation/index.html"
                    "/sw.js" -> "session-isolation/sw.js"
                    else -> null
                }
                val bytes = if (asset == null) {
                    "Not found".toByteArray(Charsets.UTF_8)
                } else {
                    assets.open(asset).use { it.readBytes() }
                }
                val type = if (path.endsWith(".js")) "application/javascript; charset=utf-8" else "text/html; charset=utf-8"
                val status = if (asset == null) "404 Not Found" else "200 OK"
                val out = client.getOutputStream()
                val headers = "HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nCache-Control: no-store\r\nService-Worker-Allowed: /\r\nConnection: close\r\n\r\n"
                out.write(headers.toByteArray(Charsets.UTF_8))
                out.write(bytes)
                out.flush()
            } catch (_: Exception) { }
        }
    }

    override fun close() {
        running = false
        try { server.close() } catch (_: Exception) { }
    }
}
