package me.ash.reader.ui.page.home.brief

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DailyBriefPageViewModelTest {

    private fun dateItem(dayKey: String, count: Int = 5): ArticleDateJumpItem {
        val date: Date = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dayKey)!!
        return ArticleDateJumpItem(
            date = date,
            articleCount = count,
            articleOffset = 0,
        )
    }

    @Test
    fun `computeNewArticleDelta returns positive delta equal zero and clamps negative`() {
        assertEquals(4, computeNewArticleDelta(currentCount = 14, cachedTotalCount = 10))
        assertEquals(0, computeNewArticleDelta(currentCount = 10, cachedTotalCount = 10))
        assertEquals(0, computeNewArticleDelta(currentCount = 7, cachedTotalCount = 10))
    }

    @Test
    fun `resolveAdjacentBriefDates handles newest middle oldest unsorted duplicates and missing`() {
        val d20 = dateItem("2026-12-20")
        val d22 = dateItem("2026-12-22")
        val d24 = dateItem("2026-12-24")
        val d22Dup = dateItem("2026-12-22", count = 9)
        val input = listOf(d22, d20, d24, d22Dup)

        val newest = resolveAdjacentBriefDates(input, "2026-12-24")
        assertNull(newest.newer)
        assertEquals(d22.date.time, newest.older?.date?.time)

        val middle = resolveAdjacentBriefDates(input, "2026-12-22")
        assertEquals(d24.date.time, middle.newer?.date?.time)
        assertEquals(d20.date.time, middle.older?.date?.time)

        val oldest = resolveAdjacentBriefDates(input, "2026-12-20")
        assertEquals(d22.date.time, oldest.newer?.date?.time)
        assertNull(oldest.older)

        val missing = resolveAdjacentBriefDates(input, "2026-12-19")
        assertNull(missing.newer)
        assertNull(missing.older)

        val empty = resolveAdjacentBriefDates(emptyList(), "2026-12-22")
        assertNull(empty.newer)
        assertNull(empty.older)
    }
}
