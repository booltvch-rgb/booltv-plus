package com.bool.iptv
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

fun main() {
    val payload = ByteArray(800000) { (it % 251).toByte() }
    val reads = AtomicInteger()
    val tailReady = CountDownLatch(1)
    val server = TelegramStreamServer(payload.size.toLong(), "video/mp4") { offset, n, alive ->
        check(alive()); reads.incrementAndGet(); if (offset >= 256 * 1024) check(tailReady.await(8, TimeUnit.SECONDS)); payload.copyOfRange(offset.toInt(), minOf(offset.toInt() + n, payload.size))
    }
    fun connection(url: String = server.url, method: String = "GET", range: String? = null): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method; connectTimeout = 2000; readTimeout = 5000
        if (range != null) setRequestProperty("Range", range)
    }
    try {
        connection(method = "HEAD").let { c -> check(c.responseCode == 200); check(c.contentLengthLong == payload.size.toLong()); check(reads.get() == 0); c.disconnect() }
        connection().let { c ->
            check(c.responseCode == 200)
            c.inputStream.use { input ->
                check(input.read() == (payload[0].toInt() and 255))
                tailReady.countDown()
                check(input.readBytes().contentEquals(payload.copyOfRange(1, payload.size)))
            }
            c.disconnect()
        }
        connection(range = "bytes=17-103").let { c -> check(c.responseCode == 206); check(c.getHeaderField("Content-Range") == "bytes 17-103/800000"); check(c.inputStream.readBytes().contentEquals(payload.copyOfRange(17,104))); c.disconnect() }
        connection(range = "bytes=-100").let { c -> check(c.responseCode == 206); check(c.inputStream.readBytes().contentEquals(payload.takeLast(100).toByteArray())); c.disconnect() }
        connection(range = "bytes=700000-").let { c -> check(c.responseCode == 206); check(c.inputStream.readBytes().contentEquals(payload.copyOfRange(700000,800000))); c.disconnect() }
        connection(range = "bytes=800000-").let { c -> check(c.responseCode == 416); c.disconnect() }
        connection(url = server.url.substringBeforeLast('/') + "/bad").let { c -> check(c.responseCode == 404); c.disconnect() }
        connection().let { c -> check(c.responseCode == 200); check(c.inputStream.readBytes().contentEquals(payload)); c.disconnect() }
        check(TelegramStreamServer.parseRange("bytes=1-0", 5) == null)
        check(TelegramStreamServer.parseRange("bytes=-500", 5) == (0L to 4L))
        check(TelegramStreamServer.parseRange("bytes=0-2,4-5", 10) == null)
    } finally { tailReady.countDown(); server.close() }
    check(runCatching { connection().responseCode }.isFailure)
    println("PASS: progressive first byte before tail is available, HEAD, full playback, range and suffix seek, invalid range, secret path, and shutdown")
}
