package me.ash.reader.infrastructure.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSummaryNotificationPolicyTest {
    @Test
    fun notifiesOnlySettledRunsThatAttemptedARequest() {
        assertFalse(shouldNotifyAutomaticRun(attempted = 0, completed = true))
        assertTrue(shouldNotifyAutomaticRun(attempted = 1, completed = true))
        assertFalse(shouldNotifyAutomaticRun(attempted = 10, completed = false))
    }
}
