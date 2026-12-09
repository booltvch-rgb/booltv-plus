package com.bool.iptv

import org.junit.Assert.*
import org.junit.Test

class PlusCatalogTest {
    private fun ch(name: String, id: String, url: String, headers: Map<String, String> = emptyMap()) =
        Channel(url, name, "", id, emptyList(), 1, listOf(url), headers)

    @Test fun mergeIsraeliSourcesKeepsOrderAndHeaders() {
        val primary = ch("Kan 11 HD", "Kan11.il", "https://example.org/primary.m3u8", mapOf("Referer" to "https://example.org"))
        val backup = ch("כאן 11 - גיבוי", "11", "https://example.org/backup.m3u8")
        val other = ch("קשת 12", "Keshet12.il", "https://example.org/other.m3u8")
        val merged = PlusCatalog.merge(listOf(primary, backup, other), PlusCatalog.ISRAEL)
        assertEquals(2, merged.size)
        val same = merged.first { it.urls.size == 2 }
        assertEquals(primary.urls + backup.urls, same.urls)
        assertEquals(primary.headers, same.headersFor(primary.urls.first()))
        assertTrue(same.headersFor(backup.urls.first()).isEmpty())
        assertEquals("Kan11.il", same.epgId)
        assertEquals(same.id, PlusCatalog.merge(listOf(backup, primary), PlusCatalog.ISRAEL).single().id)
    }

    @Test fun mergeVodReferencesAndDoNotMergeMovieWithSeries() {
        val a = VodItem("a", "תוכנית", "", "", "", "", true, src = "plus", refs = listOf(PlusVodRef("Stremio", "https://example.org", "series", "a")))
        val b = a.copy(id = "b", refs = listOf(PlusVodRef("Fishenzon", "", "series", "b", "https://kan.org.il/content/")))
        val c = a.copy(id = "c", series = false)
        val m = PlusCatalog.mergeVod(listOf(a, b, c))
        assertEquals(2, m.size)
        assertEquals(2, m.first { it.series }.refs.size)
    }

    @Test fun parsePlaylistAndExcludeCredentialUrls() {
        val m3u = """#EXTM3U
#EXTINF:-1 tvg-id="Kan11.il" group-title="Israel",Kan 11
https://example.org/channel.m3u8
#EXTINF:-1 radio="true",Radio
https://example.org/radio.mp3
"""
        val r = M3u.parse(1, "Demo", m3u.byteInputStream())
        assertEquals(2, r.live.values.flatten().size)
        assertTrue(r.live.values.flatten().any { it.radio })
        assertTrue(PlusCatalog.publicMedia("https://example.org/channel.m3u8"))
        assertFalse(PlusCatalog.publicMedia("https://example.org/live/user/password/123"))
        assertTrue(PlusCatalog.isVisual(ch("Mr. Bean", "", "https://example.org/channel.m3u8")))
    }
}
