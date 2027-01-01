package me.ash.reader.ui.page.home.assistant

import java.util.Date
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalAiAssistantSupportTest {

    @Test
    fun extractSearchKeywordsFromQuestion_filtersStopWordsAndKeepsEntities() {
        val keywords = extractSearchKeywordsFromQuestion("最近 DeepSeek 和 Rust 编译器有哪些进展？")
        assertEquals(listOf("DeepSeek", "Rust", "编译器有哪些进展"), keywords)

        val generic = extractSearchKeywordsFromQuestion("今天 最有 价值 文章 哪些")
        assertTrue(generic.isEmpty())
    }

    @Test
    fun extractCitedArticleIndices_deduplicatesAndBoundsIndices() {
        val reply = "推荐阅读 [2] 和 [1]，其中 [2] 的数据最详实，另外 [99] 超出范围。"
        assertEquals(listOf(2, 1), extractCitedArticleIndices(reply, maxIndex = 5))
    }

    @Test
    fun buildGlobalAiArticleContext_formatsMetadataAndReturnsCitations() {
        val feed =
            Feed(
                id = "feed-1",
                name = "Tech Weekly",
                url = "https://example.com/rss",
                groupId = "g1",
                accountId = 1,
            )
        val article =
            Article(
                id = "art-1",
                date = Date(1_700_000_000_000L),
                title = "DeepSeek Architecture Deep Dive",
                rawDescription = "<p>Raw content</p>",
                shortDescription = "Short desc",
                link = "https://example.com/1",
                feedId = "feed-1",
                accountId = 1,
                isUnread = true,
                isStarred = false,
                aiSummary = "重点拆解了 MLA 与 MoE 路由设计。",
                aiValueScore = 5,
                aiValueReason = "一手架构分析",
            )

        val (context, citations) =
            buildGlobalAiArticleContext(
                scopeLabel = "今天",
                articles = listOf(ArticleWithFeed(article = article, feed = feed)),
            )

        assertTrue(context.contains("[1] 《DeepSeek Architecture Deep Dive》"))
        assertTrue(context.contains("价值分:5/5"))
        assertTrue(context.contains("一手架构分析"))
        assertTrue(context.contains("重点拆解了 MLA"))
        assertEquals(1, citations.size)
        assertEquals("art-1", citations.first().articleId)
        assertEquals(5, citations.first().valueScore)
    }

    @Test
    fun formatGlobalAiMessageMarkdown_linksCitationsAndRoundTripsArticleId() {
        val cited =
            listOf(
                GlobalAiCitedArticle(
                    index = 1,
                    articleId = "acc1/feed:2?item=3",
                    title = "DeepSeek Architecture",
                    feedName = "Tech Weekly",
                    valueScore = 5,
                )
            )
        val expectedUrl = encodeGlobalAiArticleLink("acc1/feed:2?item=3")

        val withBookTitle = formatGlobalAiMessageMarkdown("### 1. 《DeepSeek Architecture》 [1]\n值得精读。", cited)
        assertEquals("### 1. [DeepSeek Architecture]($expectedUrl)\n值得精读。", withBookTitle)

        val withStandalone = formatGlobalAiMessageMarkdown("强烈推荐 [1] 这篇文章。", cited)
        assertEquals("强烈推荐 [《DeepSeek Architecture》]($expectedUrl) 这篇文章。", withStandalone)

        assertEquals("acc1/feed:2?item=3", decodeGlobalAiArticleLink(expectedUrl))
    }
}
