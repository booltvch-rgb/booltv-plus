package com.bool.iptv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTransferTest {
    @Test fun measuresProgressAndSpeedAndReportsStalls() {
        val transfer = UpdateTransfer(8_000_000L)
        assertNull(transfer.snapshot(500).bytesPerSecond)
        transfer.reportBytes(2_000_000L)
        val first = transfer.snapshot(1_000)
        assertEquals(25, first.percent)
        assertEquals(0.25f, first.fraction, 0.0f)
        assertEquals(4_000_000L, first.bytesPerSecond)

        assertEquals(0L, transfer.snapshot(1_500).bytesPerSecond)
        transfer.reportBytes(3_000_000L)
        assertEquals(2_000_000L, transfer.snapshot(2_000).bytesPerSecond)
    }

    @Test fun fullDownloadTransitionsToSignatureVerification() {
        val transfer = UpdateTransfer(1_500_000L)
        transfer.snapshot(0)
        transfer.reportBytes(1_500_000L)
        transfer.beginVerification()
        val verifying = transfer.snapshot(500)
        assertTrue(verifying.verifying)
        assertEquals(100, verifying.percent)
        assertNull(verifying.bytesPerSecond)
    }
}
