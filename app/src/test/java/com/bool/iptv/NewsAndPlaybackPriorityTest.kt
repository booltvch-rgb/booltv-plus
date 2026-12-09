package com.bool.iptv

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewsAndPlaybackPriorityTest {
    @Test fun newsUsesInformativeDescriptionAndRejectsTeasers() {
        val real = "המשטרה הודיעה שהכביש נפתח מחדש לתנועה לאחר סיום הטיפול בתאונה."
        assertEquals(real, NewsText.compose("לחצו כאן לכל הפרטים", real))
        assertEquals("", NewsText.compose("מה קרה? לחצו כאן", "קראו עוד באתר"))
        assertEquals(real, NewsText.compose(real, real))
    }
    @Test fun rssParsesSummaryAndDropsStaleAndPromotionalRows() {
        val now = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", java.util.Locale.US).parse("Wed, 09 Dec 2026 12:00:00 +0000")!!.time
        val rss = """<rss version="2.0"><channel>
            <item><title>לחצו כאן לכל הפרטים</title><description><![CDATA[<p>המשטרה הודיעה שהכביש נפתח מחדש לתנועה לאחר התאונה.</p>]]></description><pubDate>Wed, 09 Dec 2026 11:50:00 +0000</pubDate><link>https://example.org/news</link></item>
            <item><title>ידיעה ישנה שאינה אמורה להופיע במבזקי היום</title><pubDate>Mon, 07 Dec 2026 11:00:00 +0000</pubDate></item>
            <item><title>קראו עוד באתר שלנו</title><pubDate>Wed, 09 Dec 2026 11:40:00 +0000</pubDate></item>
            </channel></rss>"""
        val result = NewsApi.parse(rss.byteInputStream(), "ynet", true, now)
        assertEquals(1, result.size)
        assertEquals("ynet", result.first().source)
        assertTrue(result.first().title.startsWith("המשטרה הודיעה"))
        assertFalse(result.first().title.contains("לחצו"))
    }
    @Test fun preferKnownWorkingSourcesAndRetainEveryBackup() {
        val sources = listOf("1080p bad", "720p good", "2160p new", "SD new")
        val ranked = PlaybackPriority.order(sources, { when { "bad" in it -> -1; "good" in it -> 1; else -> 0 } }, { it })
        assertEquals(listOf("720p good", "2160p new", "SD new", "1080p bad"), ranked)
    }
    @Test fun onlyExplicitFreeViewingOptions() {
        assertTrue(PlusCatalog.freeWatch(JSONObject().put("isFree", true)))
        assertFalse(PlusCatalog.freeWatch(JSONObject()))
        assertFalse(PlusCatalog.freeWatch(JSONObject().put("isFree", true).put("isSubscription", true)))
        assertFalse(PlusCatalog.freeWatch(JSONObject().put("isFree", true).put("title", "Free trial")))
    }
}
