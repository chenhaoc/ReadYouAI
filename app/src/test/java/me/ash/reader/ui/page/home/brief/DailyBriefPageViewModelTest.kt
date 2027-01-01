package me.ash.reader.ui.page.home.brief

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.model.general.Filter
import me.ash.reader.domain.service.DailyBriefScope
import me.ash.reader.domain.service.DailyBriefTaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test
    fun `mergeTaskStateIntoListItem maps generating failed and idle states`() {
        val base =
            DailyBriefListItem(
                dateItem = dateItem("2026-12-26", count = 12),
                dayKey = "2026-12-26",
                cachedRecord = null,
                newArticleDelta = 0,
            )

        val generatingZero = mergeTaskStateIntoListItem(base, DailyBriefTaskState.Generating(0))
        assertTrue(generatingZero.isGenerating)
        assertEquals(0, generatingZero.generatingArticleCount)
        assertNull(generatingZero.errorMessage)

        val generatingCount = mergeTaskStateIntoListItem(base, DailyBriefTaskState.Generating(42))
        assertTrue(generatingCount.isGenerating)
        assertEquals(42, generatingCount.generatingArticleCount)
        assertNull(generatingCount.errorMessage)

        val failed = mergeTaskStateIntoListItem(generatingCount, DailyBriefTaskState.Failed("timeout"))
        assertFalse(failed.isGenerating)
        assertEquals(0, failed.generatingArticleCount)
        assertEquals("timeout", failed.errorMessage)

        val idle = mergeTaskStateIntoListItem(failed, null)
        assertFalse(idle.isGenerating)
        assertEquals(0, idle.generatingArticleCount)
        assertNull(idle.errorMessage)
    }

    @Test
    fun `isSourceFilterChanged handles global non-global legacy and changed signatures`() {
        assertFalse(
            isSourceFilterChanged(
                isGlobalScope = false,
                currentFilterSignature = "m=1|g=g1|f=",
                cachedFilterSignature = "",
            )
        )
        assertFalse(
            isSourceFilterChanged(
                isGlobalScope = true,
                currentFilterSignature = "",
                cachedFilterSignature = "",
            )
        )
        assertFalse(
            isSourceFilterChanged(
                isGlobalScope = true,
                currentFilterSignature = "m=1|g=g1|f=",
                cachedFilterSignature = "m=1|g=g1|f=",
            )
        )
        assertTrue(
            isSourceFilterChanged(
                isGlobalScope = true,
                currentFilterSignature = "m=1|g=g1|f=",
                cachedFilterSignature = "",
            )
        )
        assertTrue(
            isSourceFilterChanged(
                isGlobalScope = true,
                currentFilterSignature = "",
                cachedFilterSignature = "m=2|g=|f=f1",
            )
        )
    }

    @Test
    fun `computeDailyBriefUnreadProgress handles partial referenced read last batch and all done`() {
        val partial =
            computeDailyBriefUnreadProgress(
                referencedSourceIds = listOf("a1", "a2", "a1", "a3"),
                unreadSourceIds = setOf("a1", "a2"),
                scopeUnreadIds = setOf("a1", "a2", "a4", "a5"),
            )
        assertEquals(listOf("a1", "a2"), partial.referencedUnreadIds)
        assertEquals(2, partial.referencedUnreadCount)
        assertEquals(4, partial.remainingScopeUnreadCount)
        assertEquals(2, partial.unreadAfterMarkingReferencedCount)

        val referencedReadOnlyRemaining =
            computeDailyBriefUnreadProgress(
                referencedSourceIds = listOf("a1", "a2"),
                unreadSourceIds = emptySet(),
                scopeUnreadIds = setOf("a4", "a5"),
            )
        assertEquals(0, referencedReadOnlyRemaining.referencedUnreadCount)
        assertEquals(2, referencedReadOnlyRemaining.remainingScopeUnreadCount)
        assertEquals(2, referencedReadOnlyRemaining.unreadAfterMarkingReferencedCount)

        val lastBatch =
            computeDailyBriefUnreadProgress(
                referencedSourceIds = listOf("a4", "a5"),
                unreadSourceIds = setOf("a4", "a5"),
                scopeUnreadIds = setOf("a4", "a5"),
            )
        assertEquals(2, lastBatch.referencedUnreadCount)
        assertEquals(2, lastBatch.remainingScopeUnreadCount)
        assertEquals(0, lastBatch.unreadAfterMarkingReferencedCount)

        val allDone =
            computeDailyBriefUnreadProgress(
                referencedSourceIds = listOf("a4"),
                unreadSourceIds = emptySet(),
                scopeUnreadIds = emptySet(),
            )
        assertEquals(0, allDone.referencedUnreadCount)
        assertEquals(0, allDone.remainingScopeUnreadCount)
        assertEquals(0, allDone.unreadAfterMarkingReferencedCount)
    }

    @Test
    fun `shouldDimCachedBriefCard only dims read briefs when no unread remains`() {
        assertFalse(shouldDimCachedBriefCard(isBriefRead = false, remainingUnreadCount = 0))
        assertFalse(shouldDimCachedBriefCard(isBriefRead = false, remainingUnreadCount = 5))
        assertFalse(shouldDimCachedBriefCard(isBriefRead = true, remainingUnreadCount = 3))
        assertTrue(shouldDimCachedBriefCard(isBriefRead = true, remainingUnreadCount = 0))
        assertTrue(shouldDimCachedBriefCard(isBriefRead = true, remainingUnreadCount = null))
    }

    @Test
    fun `toUnreadFollowUpScope switches all scopes to unread with appropriate labels`() {
        val alreadyUnread =
            DailyBriefScope(
                groupId = "g1",
                filterIndex = Filter.Unread.index,
                scopeLabel = "科技 · 未读",
            )
        assertEquals(
            alreadyUnread,
            alreadyUnread.toUnreadFollowUpScope("全局 · 未读", "未读", "全部"),
        )

        val globalAll =
            DailyBriefScope(
                filterIndex = Filter.All.index,
                scopeLabel = "全局 · 全部",
            )
        val globalTarget = globalAll.toUnreadFollowUpScope("全局 · 未读", "未读", "全部")
        assertEquals(Filter.Unread.index, globalTarget.filterIndex)
        assertEquals("全局 · 未读", globalTarget.scopeLabel)

        val groupAll =
            DailyBriefScope(
                groupId = "g1",
                filterIndex = Filter.All.index,
                scopeLabel = "科技 · 全部",
            )
        val groupTarget = groupAll.toUnreadFollowUpScope("全局 · 未读", "未读", "全部")
        assertEquals(Filter.Unread.index, groupTarget.filterIndex)
        assertEquals("科技 · 未读", groupTarget.scopeLabel)

        val plainGroup =
            DailyBriefScope(
                groupId = "g1",
                filterIndex = Filter.All.index,
                scopeLabel = "科技",
            )
        val plainTarget = plainGroup.toUnreadFollowUpScope("全局 · 未读", "未读", "全部")
        assertEquals(Filter.Unread.index, plainTarget.filterIndex)
        assertEquals("科技 · 未读", plainTarget.scopeLabel)
    }
}
