package com.bool.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelGroupsAndVersionsTest {
    private fun channel(id: String, name: String) = Channel(id, name, "", "", listOf("demo"), 1)

    @Test fun qualityTagsAreGroupedButDistinctStationsAndCountriesStaySeparate() {
        val channels = listOf(
            channel("hd", "IL | Sport 5 HD"), channel("4k", "IL | Sport 5 [4K]"),
            channel("sd", "IL | Sport 5 SD"), channel("plus", "Sport 5+ FHD"),
            channel("live", "Sport 5 LIVE HD"), channel("gb", "GB | Sport 5 1080p"),
        )
        val groups = ChannelGroups.build(channels, true).map { group -> group.map { it.id } }
        assertEquals(listOf(listOf("hd", "4k", "sd"), listOf("plus"), listOf("live"), listOf("gb")), groups)
        assertEquals(6, ChannelGroups.build(channels, false).size)
    }

    @Test fun updateVersionsCompareNumericallyAndRejectUnrecognizedTags() {
        assertTrue(Updates.isNewer("v1.10", "1.9"))
        assertTrue(Updates.isNewer("1.4.1", "1.4"))
        assertFalse(Updates.isNewer("1.4.0", "1.4"))
        assertFalse(Updates.isNewer("1.4-beta", "1.3.1"))
    }
}
