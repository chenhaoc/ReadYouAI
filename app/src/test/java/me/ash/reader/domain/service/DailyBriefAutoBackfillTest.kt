package me.ash.reader.domain.service

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyBriefAutoBackfillTest {

    private fun day(dayKey: String, count: Int = 5): ArticleDateJumpItem {
        val date: Date = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("$dayKey 12:00")!!
        return ArticleDateJumpItem(date = date, articleCount = count, articleOffset = 0)
    }

    @Test
    fun `selectPastBriefBackfillTargets enforces past calendar window excludes cached and empty and sorts newest first`() {
        val today = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("2026-12-27 16:00")!!
        val dates =
            listOf(
                day("2026-12-27", 20), // today -> excluded
                day("2026-12-26", 12), // yesterday -> cached -> excluded
                day("2026-12-25", 0), // empty -> excluded
                day("2026-12-24", 8), // eligible
                day("2026-12-23", 10), // outside 3-day window -> excluded
                day("2026-12-28", 3), // future -> excluded
            )

        val targets3 =
            selectPastBriefBackfillTargets(
                availableDates = dates,
                cachedDayKeys = setOf("2026-12-26"),
                todayDate = today,
                maxDays = 3,
            )
        assertEquals(1, targets3.size)
        assertEquals(
            "2026-12-24",
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(targets3.first().date),
        )

        val allUncached =
            listOf(
                day("2026-12-24", 8),
                day("2026-12-26", 12),
                day("2026-12-25", 7),
                day("2026-12-26", 12), // duplicate
                day("2026-12-22", 6),
                day("2026-12-20", 9),
                day("2026-12-23", 11),
                day("2026-12-21", 5),
                day("2026-12-19", 4),
            )
        val targets1 =
            selectPastBriefBackfillTargets(allUncached, emptySet(), today, maxDays = 1)
        assertEquals(
            listOf("2026-12-26"),
            targets1.map { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(it.date) },
        )

        val targets7 =
            selectPastBriefBackfillTargets(allUncached, emptySet(), today, maxDays = 7)
        assertEquals(
            listOf(
                "2026-12-26",
                "2026-12-25",
                "2026-12-24",
                "2026-12-23",
                "2026-12-22",
                "2026-12-21",
                "2026-12-20",
            ),
            targets7.map { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(it.date) },
        )

        assertTrue(selectPastBriefBackfillTargets(allUncached, emptySet(), today, maxDays = 0).isEmpty())
    }

    @Test
    fun `dailyBriefBackfillWorker scopes unique work name by account`() {
        assertEquals("DAILY_BRIEF_AUTO_BACKFILL:42", DailyBriefBackfillWorker.workName(42))
    }

    @Test
    fun `extractGeneratingDailyBriefCountsByDayKey filters scope and only includes generating tasks`() {
        val prefix = "acc=1|g=|f=|flt=2|q=|d="
        val states =
            mapOf(
                "${prefix}2026-12-27" to DailyBriefTaskState.Generating(candidateCount = 32),
                "${prefix}2026-12-26" to DailyBriefTaskState.Generating(candidateCount = 0),
                "${prefix}2026-12-25" to DailyBriefTaskState.Failed("network error"),
                "${prefix}" to DailyBriefTaskState.Generating(candidateCount = 5),
                "acc=1|g=g1|f=|flt=2|q=|d=2026-12-27" to DailyBriefTaskState.Generating(candidateCount = 99),
            )
        assertEquals(
            mapOf("2026-12-27" to 32, "2026-12-26" to 0),
            extractGeneratingDailyBriefCountsByDayKey(states, prefix),
        )
    }
}
