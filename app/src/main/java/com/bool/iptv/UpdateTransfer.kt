package com.bool.iptv

internal data class UpdateProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val bytesPerSecond: Long? = null,
    val verifying: Boolean = false,
) {
    val fraction: Float get() = (downloadedBytes.toDouble() / totalBytes).coerceIn(0.0, 1.0).toFloat()
    val percent: Int get() = (downloadedBytes * 100 / totalBytes).toInt().coerceIn(0, 100)
}

/** The downloader reports bytes on IO. A single UI sampler measures speed using monotonic time. */
internal class UpdateTransfer(private val totalBytes: Long) {
    init { require(totalBytes > 0) }

    @Volatile private var downloaded = 0L
    @Volatile private var verifying = false
    private var lastSampleMillis: Long? = null
    private var lastSampleBytes = 0L

    fun reportBytes(total: Long) { downloaded = total }
    fun beginVerification() { verifying = true }

    fun snapshot(nowMillis: Long): UpdateProgress {
        if (verifying) return UpdateProgress(totalBytes, totalBytes, verifying = true)
        val bytes = downloaded
        val elapsed = lastSampleMillis?.let { nowMillis - it }
        val rate = elapsed?.takeIf { it > 0 }?.let { (bytes - lastSampleBytes).coerceAtLeast(0) * 1000 / it }
        if (elapsed == null || elapsed > 0) {
            lastSampleMillis = nowMillis
            lastSampleBytes = bytes
        }
        return UpdateProgress(bytes, totalBytes, rate)
    }
}
