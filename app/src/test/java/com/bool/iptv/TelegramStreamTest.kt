package com.bool.iptv

import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class TelegramStreamTest {
    @Test fun startsBeforeCompleteDownloadAndSupportsSeeking() {
        val content = ByteArray(600000) { (it % 251).toByte() }
        val tailReady = CountDownLatch(1)
        val reads = AtomicInteger()
        val server = TelegramStreamServer(content.size.toLong(), "video/mp4") { offset, maximum, alive ->
            reads.incrementAndGet()
            if (offset >= 256 * 1024) check(tailReady.await(8, TimeUnit.SECONDS))
            check(alive())
            content.copyOfRange(offset.toInt(), minOf(content.size, offset.toInt() + maximum))
        }
        fun connect(range: String? = null, method: String = "GET", url: String = server.url): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000; readTimeout = 5000; requestMethod = method
            if (range != null) setRequestProperty("Range", range)
        }
        try {
            connect(method = "HEAD").let { c -> assertEquals(200, c.responseCode); assertEquals(content.size.toLong(), c.contentLengthLong); c.disconnect() }
            assertEquals(0, reads.get())
            connect().let { c ->
                assertEquals(200, c.responseCode)
                c.inputStream.use { input ->
                    // The remaining video is deliberately unavailable until the client receives the first bytes.
                    assertEquals(content[0].toInt() and 255, input.read())
                    tailReady.countDown()
                    assertArrayEquals(content.copyOfRange(1, content.size), input.readBytes())
                }
                c.disconnect()
            }
            connect("bytes=350000-350099").let { c -> assertEquals(206,c.responseCode); assertEquals("bytes 350000-350099/600000", c.getHeaderField("Content-Range")); assertArrayEquals(content.copyOfRange(350000,350100),c.inputStream.readBytes()); c.disconnect() }
            connect("bytes=-10").let { c -> assertEquals(206,c.responseCode); assertArrayEquals(content.copyOfRange(599990,600000), c.inputStream.readBytes()); c.disconnect() }
            connect("bytes=600000-").let { c -> assertEquals(416,c.responseCode); c.disconnect() }
            connect(url = server.url.substringBeforeLast('/') + "/invalid").let { c -> assertEquals(404,c.responseCode); c.disconnect() }
        } finally { tailReady.countDown(); server.close() }
        assertTrue(runCatching { connect().responseCode }.isFailure)
    }
}
