package com.bool.iptv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionTest {
    private val expiry = 1_800_000_000L
    private val week = 7 * 24 * 60 * 60L

    @Test fun reminderStartsExactlySevenDaysBeforeExpiry() {
        val subscription = account("Active", expiry)
        assertFalse(subscription.renewalDue(expiry - week - 1))
        assertTrue(subscription.renewalDue(expiry - week))
        assertTrue(subscription.renewalDue(expiry - 1))
        assertFalse(subscription.renewalDue(expiry))
        assertTrue(subscription.isExpired(expiry))
    }

    @Test fun explicitExpiryDoesNotDependOnDateAndMissingExpiryDoesNotTriggerANotice() {
        assertTrue(account("Expired", null).isExpired(expiry))
        assertTrue(account(" expired ", expiry + week).isExpired(expiry))
        assertFalse(account("Expired", expiry + week).renewalDue(expiry))
        assertFalse(account("Active", null).isExpired(expiry))
        assertFalse(account("Active", null).renewalDue(expiry))
        assertFalse(account("Banned", null).isExpired(expiry))
    }

    private fun account(status: String, expires: Long?) = AccountInfo(status, expires, "", "", null, false)
}
