package me.ash.reader.domain.service

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import me.ash.reader.domain.data.Diff
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import org.junit.Assert.assertEquals
import org.junit.Test

class DailyBriefUnreadFilterTest {

    private fun article(id: String, dayKey: String, isUnread: Boolean): ArticleWithFeed {
        val date: Date = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dayKey)!!
        return ArticleWithFeed(
            article =
                Article(
                    id = id,
                    date = date,
                    title = "Title $id",
                    rawDescription = "Body $id",
                    shortDescription = "Short $id",
                    link = "https://example.com/$id",
                    feedId = "f1",
                    accountId = 1,
                    isUnread = isUnread,
                ),
            feed =
                Feed(
                    id = "f1",
                    name = "Feed 1",
                    url = "https://example.com/feed",
                    groupId = "g1",
                    accountId = 1,
                ),
        )
    }

    @Test
    fun filterUnreadArticlesWithDiffMap_appliesInMemoryReadAndUnreadOverrides() {
        val articles =
            listOf(
                article("db-unread-still-unread", "2027-01-01", isUnread = true),
                article("db-unread-mem-read", "2027-01-01", isUnread = true),
                article("db-read-mem-unread", "2027-01-01", isUnread = false),
                article("db-read-still-read", "2027-01-01", isUnread = false),
            )
        val diffs =
            mapOf(
                "db-unread-mem-read" to Diff(isUnread = false, articleId = "db-unread-mem-read", feedId = "f1"),
                "db-read-mem-unread" to Diff(isUnread = true, articleId = "db-read-mem-unread", feedId = "f1"),
            )

        val result = filterUnreadArticlesWithDiffMap(articles, diffs).map { it.article.id }

        assertEquals(listOf("db-unread-still-unread", "db-read-mem-unread"), result)
    }

    @Test
    fun applyDiffMapToUnreadCountsByDay_adjustsCountsAndClampsAtZero() {
        val base = mapOf("2027-01-01" to 2, "2026-12-31" to 1)
        val diffArticles =
            listOf(
                article("a1", "2027-01-01", isUnread = true),
                article("a2", "2027-01-01", isUnread = false),
                article("a3", "2026-12-31", isUnread = true),
                article("a4", "2026-12-31", isUnread = true),
                article("a5", "2026-12-30", isUnread = false),
            )
        val diffs =
            mapOf(
                "a1" to Diff(isUnread = false, articleId = "a1", feedId = "f1"),
                "a2" to Diff(isUnread = false, articleId = "a2", feedId = "f1"),
                "a3" to Diff(isUnread = false, articleId = "a3", feedId = "f1"),
                "a4" to Diff(isUnread = false, articleId = "a4", feedId = "f1"),
                "a5" to Diff(isUnread = true, articleId = "a5", feedId = "f1"),
            )

        val adjusted = applyDiffMapToUnreadCountsByDay(base, diffArticles, diffs)

        assertEquals(mapOf("2027-01-01" to 1, "2026-12-31" to 0, "2026-12-30" to 1), adjusted)
    }
}
