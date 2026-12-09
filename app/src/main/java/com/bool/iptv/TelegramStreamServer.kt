package com.bool.iptv

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** One short-lived, authenticated loopback-only HTTP endpoint; supports seek/range for Media3 and VLC. */
internal class TelegramStreamServer(
    private val size: Long,
    private val mime: String,
    private val readPart: (offset: Long, maximum: Int, alive: () -> Boolean) -> ByteArray
) : Closeable {
    private val token = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it.toInt() and 255) }
    private val path = "/$token/video"
    private val stopped = AtomicBoolean(false)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val workers = ThreadPoolExecutor(4, 4, 0, TimeUnit.SECONDS, ArrayBlockingQueue<Runnable>(8), { r -> Thread(r, "tg-video-request").apply { isDaemon = true } })
    val url = "http://127.0.0.1:${server.localPort}$path"
    init {
        require(size > 0)
        Thread({
            while (!stopped.get()) {
                val s = try { server.accept() } catch (_: IOException) { break }
                if (stopped.get()) { s.close(); break }
                sockets.add(s)
                try { workers.execute { try { handle(s) } catch (_: Exception) { } finally { sockets.remove(s); runCatching { s.close() } } } }
                catch (_: Exception) { sockets.remove(s); runCatching { s.close() } }
            }
        }, "tg-video-loopback").apply { isDaemon = true; start() }
    }
    private fun line(input: BufferedInputStream): String? {
        val b = StringBuilder()
        while (b.length < 8192) {
            val c = input.read()
            if (c == -1) return null
            if (c == 10) return b.toString().trimEnd('\r')
            b.append(c.toChar())
        }
        throw IOException("HTTP line too long")
    }
    private fun handle(s: Socket) {
        s.soTimeout = 10_000
        val input = BufferedInputStream(s.getInputStream())
        val out = BufferedOutputStream(s.getOutputStream())
        fun response(code: String, length: Long, extra: String = "", type: String = "application/octet-stream") {
            out.write(("HTTP/1.1 $code\r\nContent-Type: $type\r\nContent-Length: $length\r\nAccept-Ranges: bytes\r\nCache-Control: no-store\r\nConnection: close\r\n$extra\r\n").toByteArray(Charsets.US_ASCII)); out.flush()
        }
        val req = line(input)?.split(' ') ?: return
        if (req.size != 3 || req[1] != path) { response("404 Not Found", 0); return }
        if (req[0] !in listOf("GET", "HEAD")) { response("405 Method Not Allowed", 0); return }
        var range: String? = null
        var complete = false
        repeat(64) {
            if (!complete) {
                val header = line(input) ?: return
                if (header.isEmpty()) complete = true
                else if (header.substringBefore(':').equals("Range", true)) range = header.substringAfter(':').trim()
            }
        }
        if (!complete) { response("400 Bad Request", 0); return }
        val span = parseRange(range, size)
        if (span == null) { response("416 Range Not Satisfiable", 0, "Content-Range: bytes */$size\r\n"); return }
        val (start, end) = span
        val count = end - start + 1
        val extra = if (range != null) "Content-Range: bytes $start-$end/$size\r\n" else ""
        val status = if (range == null) "200 OK" else "206 Partial Content"
        val safeMime = mime.takeIf { it.matches(Regex("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+")) } ?: "application/octet-stream"
        if (req[0] == "HEAD") { response(status, count, extra, safeMime); return }
        val alive = { !stopped.get() && !s.isClosed && !Thread.currentThread().isInterrupted }
        // Get the first small chunk before sending headers, so unavailable streams can fail cleanly.
        var pos = start
        var chunk = try { readPart(pos, minOf(CHUNK.toLong(), count).toInt(), alive) } catch (_: Exception) { response("503 Service Unavailable", 0); return }
        if (chunk.isEmpty() || chunk.size.toLong() > count) { response("503 Service Unavailable", 0); return }
        response(status, count, extra, safeMime)
        while (pos <= end && alive()) {
            if (chunk.isEmpty() || chunk.size.toLong() > end - pos + 1) throw IOException("Invalid media chunk")
            out.write(chunk); out.flush(); pos += chunk.size
            if (pos <= end) chunk = readPart(pos, minOf(CHUNK.toLong(), end - pos + 1).toInt(), alive)
        }
    }
    override fun close() {
        if (!stopped.compareAndSet(false, true)) return
        runCatching { server.close() }
        sockets.forEach { runCatching { it.close() } }
        workers.shutdownNow()
    }
    companion object {
        private const val CHUNK = 256 * 1024
        internal fun parseRange(header: String?, size: Long): Pair<Long, Long>? {
            if (size <= 0) return null
            if (header == null) return 0L to size - 1
            val match = Regex("(?i)^bytes=(\\d*)-(\\d*)$").matchEntire(header.trim()) ?: return null
            val a = match.groupValues[1]; val b = match.groupValues[2]
            if (a.isEmpty()) {
                val suffix = b.toLongOrNull()?.takeIf { it > 0 } ?: return null
                return (size - suffix.coerceAtMost(size)) to size - 1
            }
            val start = a.toLongOrNull()?.takeIf { it in 0 until size } ?: return null
            val end = if (b.isEmpty()) size - 1 else (b.toLongOrNull() ?: return null).coerceAtMost(size - 1)
            return if (end >= start) start to end else null
        }
    }
}
