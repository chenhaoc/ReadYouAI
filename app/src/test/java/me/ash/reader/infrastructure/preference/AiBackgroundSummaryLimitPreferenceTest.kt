package me.ash.reader.infrastructure.preference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AiBackgroundSummaryLimitPreferenceTest {
    @Test
    fun defaultLimitIsTwentyFive() {
        assertEquals(25, AiBackgroundSummaryLimitPreference.default.value)
        assertEquals(25, AiBackgroundSummaryLimitPreference.default.limit)
    }

    @Test
    fun valuesExposeOnlySupportedBoundedLimits() {
        assertEquals(
            listOf(10, 25, 50, 100, 500),
            AiBackgroundSummaryLimitPreference.values.map { it.value },
        )
        assertEquals(
            listOf(10, 25, 50, 100, 500),
            AiBackgroundSummaryLimitPreference.values.map { it.limit },
        )
    }

    @Test
    fun legacyUnlimitedValueMigratesToFiveHundred() {
        assertSame(
            AiBackgroundSummaryLimitPreference.FiveHundred,
            AiBackgroundSummaryLimitPreference.fromValue(-1),
        )
    }

    @Test
    fun unknownValueFallsBackToDefault() {
        assertSame(AiBackgroundSummaryLimitPreference.default, AiBackgroundSummaryLimitPreference.fromValue(999))
    }
}
