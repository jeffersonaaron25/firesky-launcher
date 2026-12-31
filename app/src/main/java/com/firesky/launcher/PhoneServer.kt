package com.firesky.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** A single private interface, no wildcard bind, proxy headers, arbitrary paths or keep-alive. */
internal class PhoneServer(
    private val ctx: Context,
    val address: InetAddress,
    requestedPort: Int,
    private val exchange: (String) -> String?,
) {
    companion object {
        const val LIMIT = 6
        private val files = mapOf(
            "/" to "index.html", "/page.css" to "page.css", "/noble.js" to "noble.js",
            "/helper.js" to "helper.js",
            "/wire.js" to "wire.js", "/page.js" to "page.js", "/noble.LICENSE" to "noble.LICENSE",
        )
    }

    private val listener = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(address, requestedPort), LIMIT)
    }
    val port = listener.localPort
    val host = address.hostAddress + ":" + port
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val timer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private val workers = ThreadPoolExecutor(0, LIMIT, 10, TimeUnit.SECONDS, SynchronousQueue())
    private var since = System.nanoTime()
    private val failures = mutableMapOf<InetAddress, Int>()

    @Synchronized private fun limited(ip: InetAddress, failed: Boolean = false): Boolean {
        val now = System.nanoTime()
        if (now - since > 60_000_000_000L) { failures.clear(); since = now }
        if (failed) failures[ip] = failures.getOrDefault(ip, 0) + 1
        return failures.getOrDefault(ip, 0) >= 12 || failures.values.sum() >= 60
    }

    fun start() {
        thread(name = "phone-listen", isDaemon = true) {
            while (!listener.isClosed) {
                val socket = runCatching { listener.accept() }.getOrNull() ?: break
                clients.add(socket)
                runCatching {
                    workers.execute {
                        // Also bound a trickle of headers and phones that never read the reply.
                        runCatching {
                            val deadline = timer.schedule({ runCatching { socket.close() } }, 22, TimeUnit.SECONDS)
                            try { socket.use(::serve) } finally { deadline.cancel(false) }
                        }
                        drop(socket)
                    }
                }.onFailure { drop(socket) }
            }
        }
    }

    private fun drop(socket: Socket) {
        clients.remove(socket)
        runCatching { socket.close() }
    }

    fun stop() {
        runCatching { listener.close() }
        clients.forEach(::drop)
        workers.shutdownNow()
        timer.shutdownNow()
    }

    private fun serve(socket: Socket) {
        socket.soTimeout = 3500
        val ip = socket.inetAddress
        if (!ip.isSiteLocalAddress && !(address.isLoopbackAddress && ip.isLoopbackAddress)) return
        val input = BufferedInputStream(socket.getInputStream())
        val head = StringBuilder()
        while (head.length < 8192 && !head.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b !in 32..126 && b != 13 && b != 10) return
            head.append(b.toChar())
        }
        if (!head.endsWith("\r\n\r\n")) return
        val lines = head.toString().dropLast(4).split("\r\n")
        val request = lines.first().split(' ')
        if (request.size != 3 || request[2] != "HTTP/1.1") return
        val (method, path) = request
        val headers = mutableMapOf<String, String>()
        for (line in lines.drop(1)) {
            val name = line.substringBefore(':').lowercase()
            if (':' !in line || name.trim() != name || headers.put(name, line.substringAfter(':').trim()) != null) return
        }
        val origin = headers["origin"]
        if (headers["host"] != host || (origin != null && origin != "http://$host") ||
            (method == "POST" && origin == null)) return reply(socket, 403)
        if ("transfer-encoding" in headers) return reply(socket, 400)
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..8192) return reply(socket, 413)
        if (method == "GET" && length == 0) {
            if (path == "/icon.png") return reply(socket, 200, icon, "image/png")
            val file = files[path] ?: return reply(socket, 404)
            val type = when (file.substringAfterLast('.')) {
                "js" -> "text/javascript"
                "css" -> "text/css"
                "html" -> "text/html"
                else -> "text/plain"
            }
            return reply(socket, 200, ctx.assets.open("phone/$file").use { it.readBytes() }, type)
        }
        if (method != "POST" || path != "/api" || length == 0) return reply(socket, 400)
        if (limited(ip)) return reply(socket, 429)
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(bytes, read, length - read)
            if (n < 0) return
            read += n
        }
        val result = exchange(String(bytes, Charsets.UTF_8))
        if (result == null) {
            limited(ip, failed = true)
            return reply(socket, 403)
        }
        reply(socket, 200, result.toByteArray(), "application/json")
    }

    /** FireSky's own icon, for one on the phone's home screen. It fills the square: phones round it themselves. */
    private val icon by lazy {
        val b = Bitmap.createBitmap(180, 180, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(0xFF1A1636.toInt())
        ctx.getDrawable(R.drawable.icon)?.apply { setBounds(-8, -8, 188, 188); draw(c) }
        ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it); b.recycle() }.toByteArray()
    }

    private fun reply(s: Socket, status: Int, data: ByteArray = byteArrayOf(), type: String = "text/plain") {
        val headers = listOf(
            "HTTP/1.1 $status " + if (status == 200) "OK" else "Rejected",
            "Content-Type: $type" + if (type.startsWith("image")) "" else "; charset=utf-8", "Content-Length: " + data.size,
            "Connection: close", "Cache-Control: no-store", "Referrer-Policy: no-referrer",
            "X-Content-Type-Options: nosniff", "Cross-Origin-Resource-Policy: same-origin",
            "Content-Security-Policy: default-src 'none'; base-uri 'none'; frame-ancestors 'none'; " +
                "form-action 'none'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'",
        )
        s.getOutputStream().apply {
            write(headers.joinToString("\r\n", postfix = "\r\n\r\n").toByteArray())
            write(data)
            flush()
        }
    }
}
