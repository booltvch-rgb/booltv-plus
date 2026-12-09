package com.bool.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IsraeliEpgTest {
    @Test
    fun localSchedulesWinWithForeignProviderIdsAndDistinctSportVariants() {
        val now = System.currentTimeMillis()
        val format = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val start = format.format(Date(now - 60_000))
        val end = format.format(Date(now + 60_000))
        fun guide(id: String, name: String, title: String) =
            """<channel id="$id"><display-name>$name</display-name></channel>
                <programme channel="$id" start="$start" stop="$end">
                <title lang="en">Foreign title</title><title lang="he">$title</title>
                <title lang="ru">Другая программа</title></programme>"""
        val israel = "<tv>" + guide("כאן.11.il", "כאן 11", "לוח כאן") +
            guide("5SPORT.HD.il", "5SPORT HD", "משחק ספורט") +
            guide("5LIVE.HD.il", "5LIVE HD", "משחק לייב") +
            guide("5GOLD.il", "5GOLD", "משחק גולד") + "</tv>"
        val foreign = """<tv><channel id="sport5.uk"><display-name>Sport 5</display-name></channel>
            <programme channel="sport5.uk" start="$start" stop="$end"><title lang="en">UK schedule</title></programme></tv>"""
        val xmltv = Xmltv { url, consume ->
            consume((if (url == Xmltv.ISRAEL_GUIDE) israel else foreign).byteInputStream())
        }
        xmltv.load(listOf("https://example.com/foreign.xml", Xmltv.ISRAEL_GUIDE))
        val repo = EpgRepo({ null }, xmltv)
        fun channel(name: String, epgId: String = "") = Channel("1", name, "", epgId, emptyList(), 1)
        assertEquals("לוח כאן", repo.programs(channel("IL | 11"), full = true).single().title)
        assertEquals("משחק ספורט", repo.programs(channel("Sport 5 HD", "sport5.uk")).single().title)
        assertEquals("משחק לייב", repo.programs(channel("IL: Sport5 LIVE HD")).single().title)
        assertEquals("משחק גולד", repo.programs(channel("ספורט 5 גולד")).single().title)
        assertFalse(xmltv.isIsraeli(channel("GB | Sport 5", "sport5.uk"), null))
        assertEquals("UK schedule", repo.programs(channel("GB | Sport 5", "sport5.uk")).single().title)
    }

    @Test
    fun fuzzyGuideMatchingIndexesLargeListsAndRebuildsAfterReload() {
        val now = System.currentTimeMillis()
        val fmt = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val start = fmt.format(Date(now - 60_000))
        val end = fmt.format(Date(now + 60_000))
        var target = "sport.original.gb"
        val xmltv = Xmltv { _, consume ->
            val xml = buildString {
                append("<tv>")
                for (i in 100..3100) {
                    append("<channel id='guide.$i'><display-name>Sports Channel $i Main</display-name></channel>")
                    append("<programme channel='guide.$i' start='$start' stop='$end'><title>Match</title></programme>")
                }
                append("<channel id='$target'><display-name>Sports Channel 24 Main</display-name></channel>")
                append("<programme channel='$target' start='$start' stop='$end'><title>Correct match</title></programme></tv>")
            }
            consume(xml.byteInputStream())
        }
        val source = listOf("https://example.invalid/fixture.xml")
        xmltv.load(source)
        assertEquals(target, xmltv.confident("", "Sports 24 Main Premier"))
        target = "sport.reloaded.gb"
        xmltv.load(source)
        assertEquals(target, xmltv.confident("", "Sports 24 Main Premier"))
    }
}
