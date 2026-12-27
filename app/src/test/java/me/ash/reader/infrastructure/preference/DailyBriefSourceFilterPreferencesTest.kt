package me.ash.reader.infrastructure.preference

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyBriefSourceFilterPreferencesTest {

    @Test
    fun `isActive and signature handle all empty and order independence`() {
        val allFilter =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.All,
                groupIds = setOf("g1"),
                feedIds = setOf("f1"),
            )
        assertFalse(allFilter.isActive)
        assertEquals("", allFilter.signature())

        val emptyInclude = DailyBriefSourceFilter(mode = DailyBriefSourceFilterMode.Include)
        assertFalse(emptyInclude.isActive)
        assertEquals("", emptyInclude.signature())

        val includeA =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.Include,
                groupIds = setOf("g2", "g1"),
                feedIds = setOf("f3", "f1"),
            )
        val includeB =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.Include,
                groupIds = setOf("g1", "g2"),
                feedIds = setOf("f1", "f3"),
            )
        assertTrue(includeA.isActive)
        assertEquals("m=1|g=g1,g2|f=f1,f3", includeA.signature())
        assertEquals(includeA.signature(), includeB.signature())

        val excludeFeedsOnly =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.Exclude,
                feedIds = setOf("f9"),
            )
        assertTrue(excludeFeedsOnly.isActive)
        assertEquals("m=2|g=|f=f9", excludeFeedsOnly.signature())
        assertEquals(listOf(DAILY_BRIEF_IMPOSSIBLE_SOURCE_ID), excludeFeedsOnly.sqlGroupIds())
        assertEquals(listOf("f9"), excludeFeedsOnly.sqlFeedIds())
    }

    @Test
    fun `scopedToAccount and mergeAccountDailyBriefSourceIds preserve other accounts and drop stale ids`() {
        val raw =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.Exclude,
                groupIds = setOf("acc1-g1", "acc2-g1", "stale-g"),
                feedIds = setOf("acc1-f1", "acc2-f1", "stale-f"),
            )
        val scoped =
            raw.scopedToAccount(
                accountGroupIds = setOf("acc1-g1", "acc1-g2"),
                accountFeedIds = setOf("acc1-f1", "acc1-f2"),
            )
        assertEquals(DailyBriefSourceFilterMode.Exclude, scoped.mode)
        assertEquals(setOf("acc1-g1"), scoped.groupIds)
        assertEquals(setOf("acc1-f1"), scoped.feedIds)

        val mergedGroups =
            mergeAccountDailyBriefSourceIds(
                storedAllIds = setOf("acc1-g1", "acc2-g1"),
                accountAllIds = setOf("acc1-g1", "acc1-g2"),
                updatedAccountSelectedIds = setOf("acc1-g2"),
            )
        assertEquals(setOf("acc2-g1", "acc1-g2"), mergedGroups)
    }

    @Test
    fun `toggleDailyBriefSourceGroup and toggleDailyBriefSourceFeed maintain clean group feed state`() {
        val groupFeeds = listOf("f1", "f2", "f3")

        val (g1, f1) =
            toggleDailyBriefSourceGroup(
                selectedGroupIds = emptySet(),
                selectedFeedIds = setOf("f1", "other"),
                groupId = "g1",
                groupFeedIds = groupFeeds,
            )
        assertEquals(setOf("g1"), g1)
        assertEquals(setOf("other"), f1)

        val (g2, f2) =
            toggleDailyBriefSourceFeed(
                selectedGroupIds = g1,
                selectedFeedIds = f1,
                groupId = "g1",
                feedId = "f2",
                groupFeedIds = groupFeeds,
            )
        assertTrue(g2.isEmpty())
        assertEquals(setOf("other", "f1", "f3"), f2)

        val (g3, f3) =
            toggleDailyBriefSourceFeed(
                selectedGroupIds = g2,
                selectedFeedIds = f2,
                groupId = "g1",
                feedId = "f2",
                groupFeedIds = groupFeeds,
            )
        assertTrue(g3.isEmpty())
        assertEquals(setOf("other", "f1", "f2", "f3"), f3)

        val (g4, f4) =
            toggleDailyBriefSourceGroup(
                selectedGroupIds = g3,
                selectedFeedIds = f3,
                groupId = "g1",
                groupFeedIds = groupFeeds,
            )
        assertTrue(g4.isEmpty())
        assertEquals(setOf("other"), f4)
    }

    @Test
    fun `formatDailyBriefSourceFilterBadgeText formats zh and en badges`() {
        assertNull(formatDailyBriefSourceFilterBadgeText(DailyBriefSourceFilter(), Locale.SIMPLIFIED_CHINESE))

        val includeGroups =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.Include,
                groupIds = setOf("g1", "g2"),
            )
        assertEquals("仅 2 分组", formatDailyBriefSourceFilterBadgeText(includeGroups, Locale.SIMPLIFIED_CHINESE))
        assertEquals("Only 2 grp", formatDailyBriefSourceFilterBadgeText(includeGroups, Locale.US))

        val excludeMixed =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.Exclude,
                groupIds = setOf("g1"),
                feedIds = setOf("f1", "f2", "f3"),
            )
        assertEquals("排除 1 组 3 源", formatDailyBriefSourceFilterBadgeText(excludeMixed, Locale.SIMPLIFIED_CHINESE))
        assertEquals("Excl. 1g 3f", formatDailyBriefSourceFilterBadgeText(excludeMixed, Locale.US))

        val includeFeeds =
            DailyBriefSourceFilter(
                mode = DailyBriefSourceFilterMode.Include,
                feedIds = setOf("f1"),
            )
        assertEquals("仅 1 源", formatDailyBriefSourceFilterBadgeText(includeFeeds, Locale.SIMPLIFIED_CHINESE))
        assertEquals("Only 1 src", formatDailyBriefSourceFilterBadgeText(includeFeeds, Locale.US))
    }

    @Test
    fun `encode and decode id sets handle whitespace and order`() {
        val decoded = decodeDailyBriefSourceIdSet(" f2 \n\n f1 \n f2 ")
        assertEquals(setOf("f1", "f2"), decoded)
        assertEquals("f1\nf2", encodeDailyBriefSourceIdSet(decoded))
    }
}
