package me.ash.reader.domain.service

import java.util.Calendar
import me.ash.reader.infrastructure.preference.KeepArchivedPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleReaderRssServiceTest {

    @Test
    fun buildGoogleReaderArticleContent_strips_video_control_noise_from_summary() {
        val summaryHtml =
            """
            <div>
              <p><img src="https://example.com/cover.jpg" alt="video cover" /></p>
              <p>已关注 关注 直播 分享 赞 关闭</p>
              <p>倍速播放中 0.5倍 1.0倍 超清 流畅</p>
              <p>视频详情</p>
              <p>真正的正文从这里开始。</p>
            </div>
            """.trimIndent()

        val content =
            buildGoogleReaderArticleContent(
                summaryContent = summaryHtml,
                articleUrl = "https://example.com/post",
            )

        assertTrue(content.rawDescription.contains("cover.jpg"))
        assertTrue(content.rawDescription.contains("""class="ry-video-cover""""))
        assertTrue(content.rawDescription.contains("""data-ry-video-cover="1""""))
        assertTrue(content.rawDescription.contains("""href="https://example.com/post""""))
        assertTrue(content.rawDescription.contains("真正的正文从这里开始"))
        assertFalse(content.rawDescription.contains("倍速播放中"))
        assertFalse(content.rawDescription.contains("视频详情"))
        assertTrue(content.shortDescription.contains("真正的正文从这里开始"))
        assertFalse(content.shortDescription.contains("倍速播放中"))
        assertFalse(content.shortDescription.contains("视频详情"))
    }

    @Test
    fun buildGoogleReaderArticleContent_keeps_regular_summary_content() {
        val summaryHtml =
            """
            <div>
              <p>这是一段普通摘要。</p>
              <p>里面提到播放、分享和关注，但它不是视频控件。</p>
            </div>
            """.trimIndent()

        val content =
            buildGoogleReaderArticleContent(
                summaryContent = summaryHtml,
                articleUrl = "https://example.com/post",
            )

        assertTrue(content.rawDescription.contains("这是一段普通摘要"))
        assertTrue(content.rawDescription.contains("播放、分享和关注"))
        assertTrue(content.shortDescription.contains("这是一段普通摘要"))
        assertTrue(content.shortDescription.contains("播放、分享和关注"))
    }

    @Test
    fun pendingRemoteIds_strips_account_prefix_from_article_ids() {
        val pendingArticleIds = setOf("1\$remote-a", "2\$remote-b", "remote-c")

        val remoteIds = pendingRemoteIds(pendingArticleIds)

        assertEquals(setOf("remote-a", "remote-b", "remote-c"), remoteIds)
    }

    @Test
    fun remoteIdsWithoutPending_filters_pending_local_article_state() {
        val remoteIds = setOf("remote-a", "remote-b", "remote-c")
        val pendingArticleIds = setOf("1\$remote-b")

        val filtered = remoteIdsWithoutPending(remoteIds, pendingArticleIds)

        assertEquals(setOf("remote-a", "remote-c"), filtered)
    }

    @Test
    fun computeRemoteMarkedReadIds_marks_purged_and_remote_read_items_except_pending() {
        val localUnread = setOf("a", "b", "c", "d")
        val remoteUnread = setOf("a")
        val pendingRead = setOf("c")

        val toMarkRead = computeRemoteMarkedReadIds(localUnread, remoteUnread, pendingRead)

        assertEquals(setOf("b", "d"), toMarkRead)
        assertEquals(
            emptySet<String>(),
            computeRemoteMarkedReadIds(
                localUnreadIds = localUnread,
                remoteUnreadIds = remoteUnread,
                pendingReadRemoteIds = pendingRead,
                isRemoteUnreadComplete = false,
            ),
        )
    }

    @Test
    fun computeRemoteReadSinceEpochSeconds_caps_at_one_month_and_shortens_for_keepArchived() {
        val nowMillis = 1_760_000_000_000L
        val oneMonthAgoSec =
            Calendar.getInstance()
                .apply {
                    timeInMillis = nowMillis
                    add(Calendar.MONTH, -1)
                }
                .timeInMillis / 1000L

        assertEquals(
            oneMonthAgoSec,
            computeRemoteReadSinceEpochSeconds(nowMillis, KeepArchivedPreference.Always.value),
        )
        assertEquals(
            oneMonthAgoSec,
            computeRemoteReadSinceEpochSeconds(nowMillis, KeepArchivedPreference.For6Months.value),
        )
        assertEquals(
            (nowMillis - KeepArchivedPreference.For1Week.value) / 1000L,
            computeRemoteReadSinceEpochSeconds(nowMillis, KeepArchivedPreference.For1Week.value),
        )
    }

    @Test
    fun computeRemoteIdsToFetch_skips_pruned_read_ids_but_keeps_remote_unread_and_starred() {
        val result =
            computeRemoteIdsToFetch(
                remoteUnreadIds = setOf("u1", "pruned_now_unread", "pending_read"),
                remoteStarredIds = setOf("s1", "pruned_now_starred"),
                remoteReadIds = setOf("r1", "pruned_read", "local_read"),
                localItemIds = setOf("local_read"),
                prunedRemoteArticleIds = setOf("pruned_read", "pruned_now_unread", "pruned_now_starred"),
                pendingReadAsReadRemoteIds = setOf("pending_read"),
            )

        assertEquals(
            setOf("u1", "pruned_now_unread", "s1", "pruned_now_starred", "r1"),
            result,
        )
    }
}
