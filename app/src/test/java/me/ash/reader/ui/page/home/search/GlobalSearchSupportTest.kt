package me.ash.reader.ui.page.home.search

import java.util.Calendar
import me.ash.reader.infrastructure.android.addSearchHistoryItem
import me.ash.reader.infrastructure.android.removeSearchHistoryItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalSearchSupportTest {

    @Test
    fun addSearchHistoryItem_deduplicatesCaseInsensitiveAndCapsLength() {
        val initial = listOf("LLM", "Rust", "Kotlin")
        val updated = addSearchHistoryItem(initial, "  llm  ", maxItems = 3)
        assertEquals(listOf("llm", "Rust", "Kotlin"), updated)

        val capped = addSearchHistoryItem(updated, "Android", maxItems = 3)
        assertEquals(listOf("Android", "llm", "Rust"), capped)

        val unchanged = addSearchHistoryItem(capped, "   ", maxItems = 3)
        assertEquals(capped, unchanged)
    }

    @Test
    fun removeSearchHistoryItem_removesExactMatch() {
        assertEquals(listOf("Rust"), removeSearchHistoryItem(listOf("LLM", "Rust"), "LLM"))
    }

    @Test
    fun resolveSearchSinceDate_computesExpectedBoundaries() {
        val now =
            Calendar.getInstance().apply {
                set(2027, Calendar.JANUARY, 15, 14, 30, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        assertNull(resolveSearchSinceDate(SearchTimeRange.ALL, now))

        val today = resolveSearchSinceDate(SearchTimeRange.TODAY, now)
        assertNotNull(today)
        val cal = Calendar.getInstance().apply { time = today!! }
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))

        val sevenDays = resolveSearchSinceDate(SearchTimeRange.LAST_7_DAYS, now)
        assertNotNull(sevenDays)
        assertEquals(now - 7L * 24L * 60L * 60L * 1000L, sevenDays!!.time)

        val thirtyDays = resolveSearchSinceDate(SearchTimeRange.LAST_30_DAYS, now)
        assertNotNull(thirtyDays)
        assertTrue(thirtyDays!!.time < sevenDays.time)
    }
}
