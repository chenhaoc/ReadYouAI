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
        assertEquals(listOf("DeepSeek", "Rust", "编译器"), keywords)

        val unspacedChinese = extractSearchKeywordsFromQuestion("今天关于英伟达和芯片有什么新闻？")
        assertEquals(listOf("英伟达", "芯片"), unspacedChinese)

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
        assertEquals("强烈推荐 [〔1〕]($expectedUrl) 这篇文章。", withStandalone)

        assertEquals("acc1/feed:2?item=3", decodeGlobalAiArticleLink(expectedUrl))

        val withCodeAndBold =
            formatGlobalAiMessageMarkdown(
                "推荐 **《DeepSeek Architecture》 [1]**，代码示例 `arr[1]` 和 ```kotlin\nval x = a[1]\n``` 不应改写。",
                cited,
            )
        assertTrue(withCodeAndBold.contains("**[DeepSeek Architecture]($expectedUrl)**"))
        assertTrue(withCodeAndBold.contains("`arr[1]`"))
        assertTrue(withCodeAndBold.contains("val x = a[1]"))
        assertEquals(
            "推荐 **DeepSeek Architecture**，代码示例 `arr[1]`",
            stripGlobalAiInternalLinksForCopy(
                "推荐 **[DeepSeek Architecture]($expectedUrl)**，代码示例 `arr[1]`"
            ),
        )
    }

    @Test
    fun selectBalancedCandidatesAcrossDays_distributesAcrossMultipleDays() {
        val dayMs = 24L * 60L * 60L * 1000L
        val base = 1_750_000_000_000L
        val feed = Feed(id = "f1", name = "Feed", url = "https://example.com", groupId = "g1", accountId = 1)
        val articles =
            buildList {
                // 20 articles on day 0 (today)
                repeat(20) { i ->
                    add(
                        ArticleWithFeed(
                            article =
                                Article(
                                    id = "d0-$i",
                                    date = Date(base - i * 1000L),
                                    title = "Today $i",
                                    rawDescription = "",
                                    shortDescription = "",
                                    link = "https://example.com/d0/$i",
                                    feedId = "f1",
                                    accountId = 1,
                                ),
                            feed = feed,
                        )
                    )
                }
                // 5 articles each on day -1 and day -2
                for (d in 1..2) {
                    repeat(5) { i ->
                        add(
                            ArticleWithFeed(
                                article =
                                    Article(
                                        id = "d$d-$i",
                                        date = Date(base - d * dayMs - i * 1000L),
                                        title = "Day -$d #$i",
                                        rawDescription = "",
                                        shortDescription = "",
                                        link = "https://example.com/d$d/$i",
                                        feedId = "f1",
                                        accountId = 1,
                                    ),
                                feed = feed,
                            )
                        )
                    }
                }
            }

        val selected = selectBalancedCandidatesAcrossDays(articles, maxCount = 9)
        assertEquals(9, selected.size)
        val byDayPrefix = selected.groupBy { it.article.id.substringBefore('-') }
        assertEquals(3, byDayPrefix["d0"]?.size)
        assertEquals(3, byDayPrefix["d1"]?.size)
        assertEquals(3, byDayPrefix["d2"]?.size)
    }

    @Test
    fun threeDigitCitationAndMaxArticlesNormalization_workAsExpected() {
        assertEquals(DEFAULT_GLOBAL_AI_MAX_ARTICLES, normalizeGlobalAiMaxArticles(0))
        assertEquals(150, normalizeGlobalAiMaxArticles(150))
        assertEquals(listOf(120), extractCitedArticleIndices("详见 [120]", maxIndex = 150))
        assertTrue(resolveSnippetCharsForArticleCount(40) > resolveSnippetCharsForArticleCount(250))
    }

    @Test
    fun matchFollowUpArticlesForDeepRead_matchesOrdinalsFirstNAndTitles() {
        val citations =
            listOf(
                GlobalAiCitedArticle(1, "id-1", "DeepSeek MLA 架构解析", "AI Lab", 5),
                GlobalAiCitedArticle(2, "id-2", "Rust 编译器并行优化实战", "Systems", 4),
                GlobalAiCitedArticle(3, "id-3", "芯片先进封装趋势报告", "Semi", 4),
            )

        val byOrdinal = matchFollowUpArticlesForDeepRead("详细对比一下第 1 篇和第二篇的方案", citations)
        assertEquals(listOf("id-1", "id-2"), byOrdinal.map { it.articleId })

        val byFirstN = matchFollowUpArticlesForDeepRead("展开讲讲前两篇的核心数据", citations)
        assertEquals(listOf("id-1", "id-2"), byFirstN.map { it.articleId })

        val byTitle = matchFollowUpArticlesForDeepRead("芯片先进封装那篇具体提了什么？", citations)
        assertEquals(listOf("id-3"), byTitle.map { it.articleId })

        val nonOrdinalPhrase = matchFollowUpArticlesForDeepRead("第一季度财报和第2代架构怎么样？", citations)
        assertTrue(nonOrdinalPhrase.isEmpty())
    }

    @Test
    fun extractCitedArticleIndices_matchesExplicitValidIndexSet() {
        val reply = "参考 [5] 与 [40]，忽略 [2]。"
        assertEquals(listOf(5, 40), extractCitedArticleIndices(reply, setOf(5, 12, 40)))
    }

    @Test
    fun buildGlobalAiConversationExportMarkdown_includesSessionAndCitations() {
        val session =
            GlobalAiSession(
                id = "s1",
                accountId = 1,
                title = "今日深度精选",
                scope = GlobalAiScope.TODAY,
                updatedAtMillis = 1_750_000_000_000L,
                messages =
                    listOf(
                        GlobalAiMessage("m1", true, "今天最有价值的文章有哪些？", 1L),
                        GlobalAiMessage(
                            id = "m2",
                            isUser = false,
                            content = "推荐阅读《DeepSeek MLA 架构解析》 [1]。",
                            createdAtMillis = 2L,
                            citedArticles =
                                listOf(
                                    GlobalAiCitedArticle(1, "id-1", "DeepSeek MLA 架构解析", "AI Lab", 5)
                                ),
                        ),
                    ),
            )
        val md = buildGlobalAiConversationExportMarkdown(session, "今天")
        assertTrue(md.contains("# 今日深度精选"))
        assertTrue(md.contains("今天最有价值的文章有哪些？"))
        assertTrue(md.contains("《DeepSeek MLA 架构解析》 · AI Lab（5分）"))
    }
}
