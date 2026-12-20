package me.ash.reader.infrastructure.preference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class AiSummaryMinLengthPreferenceTest {

    @Test
    fun defaultIsLongOneThousand() {
        assertSame(AiSummaryMinLengthPreference.Long, AiSummaryMinLengthPreference.default)
        assertEquals(1000, AiSummaryMinLengthPreference.default.value)
    }

    @Test
    fun valuesExposeExpectedThresholdsInOrder() {
        assertEquals(
            listOf(0, 400, 600, 800, 1000, 1400),
            AiSummaryMinLengthPreference.values.map { it.value },
        )
    }

    @Test
    fun fromValueMapsKnownOptionsAndFallsBackToDefault() {
        assertSame(AiSummaryMinLengthPreference.Unlimited, AiSummaryMinLengthPreference.fromValue(0))
        assertSame(AiSummaryMinLengthPreference.Short, AiSummaryMinLengthPreference.fromValue(400))
        assertSame(AiSummaryMinLengthPreference.Medium, AiSummaryMinLengthPreference.fromValue(600))
        assertSame(AiSummaryMinLengthPreference.Standard, AiSummaryMinLengthPreference.fromValue(800))
        assertSame(AiSummaryMinLengthPreference.Long, AiSummaryMinLengthPreference.fromValue(1000))
        assertSame(AiSummaryMinLengthPreference.ExtraLong, AiSummaryMinLengthPreference.fromValue(1400))
        assertSame(AiSummaryMinLengthPreference.default, AiSummaryMinLengthPreference.fromValue(-1))
        assertSame(AiSummaryMinLengthPreference.default, AiSummaryMinLengthPreference.fromValue(999))
    }
}
