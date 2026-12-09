package com.bool.iptv

import java.util.concurrent.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchMatchesTest {
    @Test fun stopsAfterFirstEightyMatchesInLibraryOrder() = runBlocking {
        var visited = 0
        val matches = searchMatches((0 until 100_000).toList()) {
            visited++
            it % 2 == 0
        }
        assertEquals((0 until 160 step 2).toList(), matches)
        assertEquals(159, visited)
    }

    @Test fun cancelledScanStopsBeforeMatchingAnotherItem() = runBlocking {
        var visited = 0
        var cancelled = false
        launch {
            try {
                searchMatches((0..100).toList()) {
                    visited++
                    cancel()
                    false
                }
            } catch (_: CancellationException) {
                cancelled = true
            }
        }.join()
        assertTrue(cancelled)
        assertEquals(1, visited)
    }
}
