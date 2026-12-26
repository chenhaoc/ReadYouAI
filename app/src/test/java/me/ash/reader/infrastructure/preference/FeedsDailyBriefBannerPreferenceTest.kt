package me.ash.reader.infrastructure.preference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedsDailyBriefBannerPreferenceTest {

    @Test
    fun defaultIsOffAndNotTogglesState() {
        assertEquals(FeedsDailyBriefBannerPreference.OFF, FeedsDailyBriefBannerPreference.default)
        assertFalse(FeedsDailyBriefBannerPreference.default.value)
        assertTrue((!FeedsDailyBriefBannerPreference.OFF).value)
        assertFalse((!FeedsDailyBriefBannerPreference.ON).value)
    }
}
