package com.bool.iptv

import java.util.Locale

/** Stable order: previously working streams first, failed streams last, quality as tie-breaker. */
internal object PlaybackPriority {
    fun quality(label: String): Int {
        val s = label.lowercase(Locale.ROOT)
        return when {
            Regex("(?<![a-z0-9])(?:2160p|4k|uhd)(?![a-z0-9])").containsMatchIn(s) -> 4
            Regex("(?<![a-z0-9])(?:1080p|1080i|fhd)(?![a-z0-9])").containsMatchIn(s) -> 3
            Regex("(?<![a-z0-9])(?:720p|hd)(?![a-z0-9])").containsMatchIn(s) -> 2
            Regex("(?<![a-z0-9])(?:480p|360p|sd)(?![a-z0-9])").containsMatchIn(s) -> 0
            else -> 1
        }
    }
    fun <T> order(items: List<T>, history: (T) -> Int, label: (T) -> String): List<T> =
        items.sortedWith(compareByDescending<T> { history(it) }.thenByDescending { quality(label(it)) })
}
