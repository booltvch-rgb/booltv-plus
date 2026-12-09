package com.bool.iptv

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VlcNetworkCacheTest {
    @Test fun usesSeparateNetworkBuffersForLiveAndOnDemandPlayback() {
        val stream = Uri.parse("https://example.test/video")
        assertEquals(4_000, vlcNetworkCacheMs(stream, live = true))
        assertEquals(7_000, vlcNetworkCacheMs(stream, live = false))
        assertNull(vlcNetworkCacheMs(Uri.parse("file:///recordings/video.ts"), live = false))
    }
}
