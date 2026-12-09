package com.bool.iptv

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real network checks of the new sources (run by hand; needs internet). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NetCheckTest {
    @Test fun sources() {
        I18n.set("en")
        val r = M3u.load(0, Playlist("Test", "m3u", "https://iptv-org.github.io/iptv/countries/il.m3u"))
        println(">> m3u: ${r.liveCats.size} cats, ${r.live.values.sumOf { it.size }} channels, epg=${r.epg} first=${r.liveCats.firstOrNull()?.name}")
        for ((l, c) in listOf("he" to "IL", "en" to "US", "fr" to "FR", "ru" to "IL")) {
            val n = NewsApi.flashes(l, c)
            println(">> news $l/$c ${NewsApi.url(l, c)}: ${n.size} · ${n.firstOrNull()?.title?.take(60)}")
            assertTrue(n.isNotEmpty())
        }
        val p = Geo.search("Ashdod", "he").first()
        println(">> geo: ${p.label} tz=${p.tz}")
        runCatching { WeatherApi.load(p, "he") }.onSuccess { println(">> weather: ${it.temp} ${it.days.map { d -> d.day }}") }.onFailure { println(">> weather: $it") }
        I18n.set("he")
        val cats = WorldRadio.categories("he", "IL")
        WorldRadio.setCategories(cats)
        println(">> radio cats: ${cats.take(3).map { it.cat.name }}")
        val st = WorldRadio.stations(cats[1], 20)
        println(">> hebrew stations: ${st.size} ${st.take(3).map { it.name }}")
        I18n.set("fr")
        val fr = FreeAi.translate(listOf("Recordings", "Channel {0}"), "fr")
        println(">> translate fr: $fr")
        assertTrue(r.live.isNotEmpty() && st.isNotEmpty())
    }
}
