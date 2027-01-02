package me.ash.reader.domain.repository

import java.util.Date
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefSourceArticle
import me.ash.reader.domain.model.ai.DailyBriefTopic
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyBriefPromptSupportTest {

    private fun article(
        id: String,
        feedId: String,
        feedName: String,
        title: String,
        dateMillis: Long,
        isUnread: Boolean = true,
        isStarred: Boolean = false,
        highlightLabel: String? = null,
        aiSummary: String? = null,
        shortDescription: String = "Short desc for $id",
    ): ArticleWithFeed =
        ArticleWithFeed(
            article =
                Article(
                    id = id,
                    date = Date(dateMillis),
                    title = title,
                    rawDescription = "<p>$shortDescription</p>",
                    shortDescription = shortDescription,
                    link = "https://example.com/$id",
                    feedId = feedId,
                    accountId = 1,
                    isUnread = isUnread,
                    isStarred = isStarred,
                    aiSummary = aiSummary,
                    highlightLabel = highlightLabel,
                ),
            feed =
                Feed(
                    id = feedId,
                    name = feedName,
                    url = "https://example.com/feed/$feedId",
                    groupId = "g1",
                    accountId = 1,
                ),
        )

    @Test
    fun selectDailyBriefCandidates_prioritizesHighlightsSummariesAndFeedDiversity() {
        val articles =
            listOf(
                article("read-1", "f1", "Feed 1", "Read", 100L, isUnread = false),
                article("unread-plain-a", "f1", "Feed 1", "Plain A", 400L),
                article("unread-plain-b", "f1", "Feed 1", "Plain B", 390L),
                article("unread-plain-c", "f2", "Feed 2", "Plain C", 300L),
                article("summary-1", "f1", "Feed 1", "Summary 1", 200L, aiSummary = "AI summary 1"),
                article("starred-1", "f2", "Feed 2", "Starred 1", 150L, isStarred = true),
                article(
                    "highlight-1",
                    "f1",
                    "Feed 1",
                    "Highlight 1",
                    160L,
                    highlightLabel = "重点",
                ),
            )

        val candidates = selectDailyBriefCandidates(articles = articles, maxArticles = 5)

        assertEquals(5, candidates.size)
        assertEquals(listOf(1, 2, 3, 4, 5), candidates.map { it.index })
        // Bucket 1: highlight + starred
        assertEquals(setOf("highlight-1", "starred-1"), candidates.take(2).map { it.articleId }.toSet())
        // Bucket 2: unread with AI summary
        assertEquals("summary-1", candidates[2].articleId)
        assertEquals("AI summary 1", candidates[2].snippet)
        // Bucket 3: round-robin across f1 and f2 before taking second f1 item
        assertEquals(setOf("unread-plain-a", "unread-plain-c"), candidates.subList(3, 5).map { it.articleId }.toSet())
    }

    @Test
    fun parseDailyBriefResponse_handlesFencedJsonDeduplicatesAndFallsBackGracefully() {
        val candidates =
            listOf(
                DailyBriefCandidate(1, "a1", "Title 1", "Feed A", "https://a/1", 10L, "s1", true, false),
                DailyBriefCandidate(2, "a2", "Title 2", "Feed B", "https://b/2", 20L, "s2", true, false),
            )

        val fenced =
            """
            ```json
            {
              "headline": "今日 AI 焦点总结",
              "topics": [
                {
                  "category": "模型",
                  "title": "新模型发布",
                  "summary": "两家媒体共同报道了新模型发布。",
                  "articleIndices": [1, 2, 1, 99]
                }
              ]
            }
            ```
            """.trimIndent()
        val parsed = parseDailyBriefResponse(fenced, candidates)
        assertEquals("今日 AI 焦点总结", parsed.headline)
        assertEquals(1, parsed.topics.size)
        assertEquals(listOf("a1", "a2"), parsed.topics.first().articleIds)
        assertEquals("模型", parsed.topics.first().category)
        assertNull(parsed.rawFallbackMarkdown)

        val fallback = parseDailyBriefResponse("Plain prose summary without JSON", candidates)
        assertTrue(fallback.topics.isEmpty())
        assertEquals("Plain prose summary without JSON", fallback.rawFallbackMarkdown)
    }

    @Test
    fun buildDailyBriefMarkdownAndTtsHtml_includeHeadlineTopicsAndSources() {
        val record =
            DailyBriefRecord(
                cacheKey = "k1",
                dayKey = "2026-12-26",
                dateMillis = 1_766_707_200_000L,
                scopeLabel = "Tech",
                generatedAtMillis = 1_766_707_200_000L,
                totalArticleCount = 12,
                analyzedArticleCount = 10,
                headline = "Headline here",
                topics =
                    listOf(
                        DailyBriefTopic(
                            title = "Topic <One>",
                            summary = "Summary & details",
                            category = "AI",
                            articleIds = listOf("a1"),
                        )
                    ),
                sourceArticles =
                    listOf(
                        DailyBriefSourceArticle("a1", "Article 1", "Feed A", "https://example.com/a1", 10L)
                    ),
            )

        val md = buildDailyBriefMarkdown(record, "2026-12-26")
        assertTrue(md.contains("# AI 每日简报 · 2026-12-26"))
        assertTrue(md.contains("Headline here"))
        assertTrue(md.contains("### 1. [AI] Topic <One>"))
        assertTrue(md.contains("- [Feed A · Article 1](https://example.com/a1)"))

        val ttsHtml = buildDailyBriefTtsHtml(record, "2026-12-26")
        assertTrue(ttsHtml.contains("Topic &lt;One&gt;"))
        assertTrue(ttsHtml.contains("Summary &amp; details"))
    }

    @Test
    fun extractCachedDailyBriefDayKeysForScope_isolatesGroupFeedAndFilter() {
        val techPrefix =
            buildDailyBriefCacheScopePrefix(
                accountId = 1,
                groupId = "g-tech",
                feedId = null,
                filterIndex = 1,
                searchContent = null,
            )
        val cachedKeys =
            setOf(
                "${techPrefix}2026-12-26",
                "${techPrefix}2026-12-25",
                buildDailyBriefCacheKey(1, "g-news", null, 1, null, "2026-12-26"),
                buildDailyBriefCacheKey(1, "g-tech", null, 2, null, "2026-12-24"),
                buildDailyBriefCacheKey(2, "g-tech", null, 1, null, "2026-12-23"),
            )

        assertEquals(
            setOf("2026-12-26", "2026-12-25"),
            extractCachedDailyBriefDayKeysForScope(cachedKeys, techPrefix),
        )
    }

    @Test
    fun parseDailyBriefCacheKey_roundTripsVariousScopesAndRejectsInvalid() {
        val globalKey = buildDailyBriefCacheKey(1, null, null, 1, null, "2026-12-26")
        assertEquals(
            ParsedDailyBriefCacheKey(1, null, null, 1, null, "2026-12-26"),
            parseDailyBriefCacheKey(globalKey),
        )

        val scopedKey = buildDailyBriefCacheKey(2, "g-ai", "f-openai", 0, "LLM|agent|d=foo", "2026-12-25")
        assertEquals(
            ParsedDailyBriefCacheKey(2, "g-ai", "f-openai", 0, "LLM|agent|d=foo", "2026-12-25"),
            parseDailyBriefCacheKey(scopedKey),
        )

        assertNull(parseDailyBriefCacheKey("invalid"))
        assertNull(parseDailyBriefCacheKey("acc=1|g=|f=|flt=1|q=|d="))
        assertNull(parseDailyBriefCacheKey("acc=abc|g=|f=|flt=1|q=|d=2026-12-26"))
    }

    @Test
    fun resolveDailyBriefSnippetLimit_scalesByTargetArticleCount() {
        assertEquals(260, resolveDailyBriefSnippetLimit(10))
        assertEquals(260, resolveDailyBriefSnippetLimit(60))
        assertEquals(160, resolveDailyBriefSnippetLimit(61))
        assertEquals(160, resolveDailyBriefSnippetLimit(150))
        assertEquals(100, resolveDailyBriefSnippetLimit(151))
        assertEquals(100, resolveDailyBriefSnippetLimit(200))
        assertEquals(100, resolveDailyBriefSnippetLimit(300))
    }

    @Test
    fun selectDailyBriefCandidates_supports200ArticlesWithDynamicCompressionAndBodyFallback() {
        val longBody = "B".repeat(400)
        val fallbackItem =
            article(
                id = "fallback-body",
                feedId = "f0",
                feedName = "Feed 0",
                title = "Short desc article",
                dateMillis = 10_000L,
                shortDescription = "Too short",
            ).let {
                it.copy(article = it.article.copy(rawDescription = "<p>$longBody</p>"))
            }

        val twoHundred =
            listOf(fallbackItem) +
                (1 until 200).map { idx ->
                    article(
                        id = "a-$idx",
                        feedId = "f-${idx % 10}",
                        feedName = "Feed ${idx % 10}",
                        title = "Title $idx",
                        dateMillis = 1_000L + idx,
                        shortDescription = "S".repeat(250),
                    )
                }

        val candidates =
            selectDailyBriefCandidates(
                articles = twoHundred,
                maxArticles = 200,
                maxTotalChars = resolveDailyBriefMaxTotalChars(200),
            )

        assertEquals(200, candidates.size)
        assertTrue(candidates.all { it.snippet.length <= 100 })
        val fallbackCandidate = candidates.first { it.articleId == "fallback-body" }
        assertEquals("B".repeat(100), fallbackCandidate.snippet)
    }

    @Test
    fun convertDailyBriefRecordForDisplay_andMarkdown_convertsTraditionalIThomeAndKeepsSimplified() {
        val record =
            DailyBriefRecord(
                cacheKey = "k-tc",
                dayKey = "2026-12-27",
                dateMillis = 1_766_793_600_000L,
                scopeLabel = "全部未读",
                generatedAtMillis = 1_766_793_600_000L,
                totalArticleCount = 3,
                analyzedArticleCount = 3,
                headline = "今日科技重點聚焦雲端與開發工具更新",
                topics =
                    listOf(
                        DailyBriefTopic(
                            title = "微軟發布新版軟體工具",
                            summary = "同步強化伺服器效能與安全性。",
                            category = "開發",
                            articleIds = listOf("ithome-1", "ithome-2", "cn-1"),
                        )
                    ),
                sourceArticles =
                    listOf(
                        DailyBriefSourceArticle(
                            articleId = "ithome-1",
                            title = "微軟推出新版軟體開發工具與伺服器更新",
                            feedName = "iThome",
                            link = "https://www.ithome.com.tw/news/1",
                            publishedAtMillis = 100L,
                            isTraditionalChinese = false,
                        ),
                        DailyBriefSourceArticle(
                            articleId = "ithome-2",
                            title = "開源專案強化網路安全防護機制",
                            feedName = "iThome",
                            link = "https://www.ithome.com.tw/news/2",
                            publishedAtMillis = 200L,
                            isTraditionalChinese = true,
                        ),
                        DailyBriefSourceArticle(
                            articleId = "cn-1",
                            title = "开源项目发布新版开发者文档",
                            feedName = "少数派",
                            link = "https://sspai.com/post/1",
                            publishedAtMillis = 300L,
                            isTraditionalChinese = false,
                        ),
                    ),
            )

        val offRecord =
            convertDailyBriefRecordForDisplay(record, TraditionalChineseConversionPreference.Off)
        assertEquals("微軟推出新版軟體開發工具與伺服器更新", offRecord.sourceArticles[0].title)

        val converted =
            convertDailyBriefRecordForDisplay(
                record,
                TraditionalChineseConversionPreference.MainlandPhrases,
            )
        assertEquals("微软推出新版软件开发工具与服务器更新", converted.sourceArticles[0].title)
        assertEquals("开源项目强化网络安全防护机制", converted.sourceArticles[1].title)
        assertEquals("开源项目发布新版开发者文档", converted.sourceArticles[2].title)
        assertTrue(converted.topics[0].title.contains("微软"))
        assertTrue(converted.topics[0].summary.contains("服务器"))

        val md =
            buildDailyBriefMarkdown(
                record = record,
                dateLabel = "2026-12-27",
                conversionMode = TraditionalChineseConversionPreference.MainlandPhrases,
            )
        assertTrue(md.contains("微软推出新版软件开发工具与服务器更新"))
        assertTrue(md.contains("开源项目强化网络安全防护机制"))
    }

    @Test
    fun formatDailyBriefTtsTitle_putsDateFirstWithoutUnifiedPrefixAndFallsBackToScope() {
        val dateMillis =
            java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
                .parse("2026-12-27 10:00")!!
                .time
        val withHeadline =
            me.ash.reader.domain.service.formatDailyBriefTtsTitle(
                dateMillis = dateMillis,
                headline = "今日聚焦模型发布与开源生态",
                scopeLabel = "全部未读",
                locale = java.util.Locale.SIMPLIFIED_CHINESE,
            )
        assertEquals("12月27日 · 今日聚焦模型发布与开源生态", withHeadline)
        assertTrue(!withHeadline.contains("AI 每日简报"))

        val withoutHeadline =
            me.ash.reader.domain.service.formatDailyBriefTtsTitle(
                dateMillis = dateMillis,
                headline = "   ",
                scopeLabel = "全部文章",
                locale = java.util.Locale.SIMPLIFIED_CHINESE,
            )
        assertEquals("12月27日 · 全部文章", withoutHeadline)
    }

    @Test
    fun parseDailyBriefResponse_toleratesNullIndicesArrayCategoryAndMalformedTopicEntries() {
        val candidates =
            listOf(
                DailyBriefCandidate(
                    index = 1,
                    articleId = "a1",
                    title = "Topic One",
                    feedName = "Feed A",
                    link = "https://example.com/1",
                    publishedAtMillis = 100L,
                    snippet = "s1",
                    hasAiSummary = true,
                    isPriority = false,
                ),
                DailyBriefCandidate(
                    index = 2,
                    articleId = "a2",
                    title = "Topic Two",
                    feedName = "Feed B",
                    link = "https://example.com/2",
                    publishedAtMillis = 200L,
                    snippet = "s2",
                    hasAiSummary = true,
                    isPriority = false,
                ),
            )
        val raw =
            """
            {
              "headline": "今日要点汇总",
              "topics": [
                {"category": ["AI", "开源"], "title": "新模型发布", "summary": "支持多模态推理。", "articleIndices": 1},
                {"category": null, "title": "无引用议题", "summary": "模型返回了 null 索引。", "articleIndices": null},
                "malformed-non-object-entry",
                {"category": "安全", "title": "漏洞修复", "summary": "已完成补丁推送。", "articleIndices": ["2", 99]}
              ]
            }
            """.trimIndent()

        val parsed = parseDailyBriefResponse(raw, candidates)
        assertNull(parsed.rawFallbackMarkdown)
        assertEquals("今日要点汇总", parsed.headline)
        assertEquals(3, parsed.topics.size)
        assertEquals("AI / 开源", parsed.topics[0].category)
        assertEquals(listOf("a1"), parsed.topics[0].articleIds)
        assertNull(parsed.topics[1].category)
        assertTrue(parsed.topics[1].articleIds.isEmpty())
        assertEquals(listOf("a2"), parsed.topics[2].articleIds)
    }

    @Test
    fun dailyBriefRecord_displayAndBaseScopeLabelAvoidDoubleFilterSuffix() {
        val fresh =
            DailyBriefRecord(
                cacheKey = "acc=1|g=|f=|flt=1|q=|d=2026-12-27",
                dayKey = "2026-12-27",
                dateMillis = 1000L,
                scopeLabel = "全部未读",
                generatedAtMillis = 1000L,
                totalArticleCount = 5,
                analyzedArticleCount = 5,
                headline = "h",
                topics = emptyList(),
                sourceArticles = emptyList(),
                sourceFilterSignature = "m=1|g=g1|f=",
                sourceFilterLabel = "仅 1 分组",
            )
        assertEquals("全部未读 · 仅 1 分组", fresh.displayScopeLabel())
        assertEquals("全部未读", fresh.baseScopeLabel())

        val legacyBaked =
            fresh.copy(
                scopeLabel = "全部未读 · 仅 1 分组",
                sourceFilterLabel = "",
            )
        assertEquals("全部未读 · 仅 1 分组", legacyBaked.displayScopeLabel())
        assertEquals("全部未读", legacyBaked.baseScopeLabel())
    }

    @Test
    fun resolveAndBuildDailyBriefMessages_injectCustomPromptWhilePreservingJsonContract() {
        assertEquals(DEFAULT_AI_DAILY_BRIEF_PROMPT, resolveAiDailyBriefPrompt(""))
        assertEquals(DEFAULT_AI_DAILY_BRIEF_PROMPT, resolveAiDailyBriefPrompt("   \n  "))
        assertEquals("请重点关注芯片与 AI 基础设施。", resolveAiDailyBriefPrompt("  请重点关注芯片与 AI 基础设施。  "))

        val candidates =
            listOf(
                DailyBriefCandidate(1, "a1", "Title 1", "Feed A", "https://a/1", 10L, "s1", true, false),
            )
        val messages =
            buildDailyBriefMessages(
                dateLabel = "2026-12-27",
                scopeLabel = "全局 · 全部",
                candidates = candidates,
                customPrompt = "请采用轻松播客口吻总结今日重点。",
            )
        val systemPrompt = messages.first().content
        assertTrue(systemPrompt.contains("请采用轻松播客口吻总结今日重点。"))
        assertTrue(systemPrompt.contains("必须只返回合法 JSON"))
        assertTrue(systemPrompt.contains("articleIndices"))
        assertTrue(systemPrompt.contains("默认参考（仅当上面的编辑要求未明确指定时适用；若上面已有明确要求，以上面要求为准）："))
        assertTrue(systemPrompt.contains("headline 约 25-50 字"))
    }

    @Test
    fun buildDailyBriefMarkdown_escapesLinkSyntaxAndSanitizesYamlNewlines() {
        val record =
            DailyBriefRecord(
                cacheKey = "acc=1|g=|f=|flt=2|q=|d=2026-12-27",
                dayKey = "2026-12-27",
                dateMillis = 1000L,
                scopeLabel = "全局\n全部",
                generatedAtMillis = 1000L,
                totalArticleCount = 1,
                analyzedArticleCount = 1,
                headline = "总览",
                topics =
                    listOf(
                        me.ash.reader.domain.model.ai.DailyBriefTopic(
                            title = "测试",
                            summary = "摘要",
                            articleIds = listOf("a1"),
                        )
                    ),
                sourceArticles =
                    listOf(
                        me.ash.reader.domain.model.ai.DailyBriefSourceArticle(
                            articleId = "a1",
                            title = "[译] 标题测试",
                            feedName = "Feed",
                            link = "https://example.com/a b(1)",
                            publishedAtMillis = 1000L,
                        )
                    ),
            )
        val md = buildDailyBriefMarkdown(record = record, dateLabel = "2026-12-27")
        assertTrue(md.contains("scope: \"全局 全部\""))
        assertTrue(md.contains("- [Feed · \\[译\\] 标题测试](https://example.com/a%20b(1%29)"))
    }

    @Test
    fun convertDailyBriefRecordForDisplay_convertsScopeLabelForTraditionalBrief() {
        val record =
            DailyBriefRecord(
                cacheKey = "acc=1|g=|f=|flt=2|q=|d=2026-12-27",
                dayKey = "2026-12-27",
                dateMillis = 1000L,
                scopeLabel = "軟體資訊",
                generatedAtMillis = 1000L,
                totalArticleCount = 1,
                analyzedArticleCount = 1,
                headline = "今日重點整理",
                topics = emptyList(),
                sourceArticles =
                    listOf(
                        me.ash.reader.domain.model.ai.DailyBriefSourceArticle(
                            articleId = "a1",
                            title = "蘋果發布新晶片",
                            feedName = "科技報",
                            link = "https://example.com/1",
                            publishedAtMillis = 1000L,
                            isTraditionalChinese = true,
                        )
                    ),
            )
        val converted =
            convertDailyBriefRecordForDisplay(
                record = record,
                mode = me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference.MainlandPhrases,
            )
        assertEquals("软件信息", converted.scopeLabel)
    }

    @Test
    fun parseDailyBriefResponse_stripsThinkTagsBeforeExtractingJson() {
        val candidates =
            listOf(
                DailyBriefCandidate(
                    index = 1,
                    articleId = "a1",
                    title = "测试新闻",
                    feedName = "Feed",
                    link = "https://example.com/a1",
                    publishedAtMillis = 1_700_000_000_000L,
                    snippet = "摘要",
                    hasAiSummary = false,
                    isPriority = false,
                )
            )
        val raw =
            """
            <think>{"fake":1,"topics":[]}</think>
            {
              "headline": "今日焦点",
              "topics": [
                {
                  "title": "主题一",
                  "summary": "要点总结",
                  "category": "科技",
                  "articleIndices": [1]
                }
              ]
            }
            """.trimIndent()

        val parsed = parseDailyBriefResponse(raw, candidates)

        assertEquals("今日焦点", parsed.headline)
        assertEquals(1, parsed.topics.size)
        assertEquals(listOf("a1"), parsed.topics.first().articleIds)
    }

    @Test
    fun parseDailyBriefResponse_repairsUnescapedQuotesNewlinesTrailingCommasAndBadEscapes() {
        val candidates =
            listOf(
                DailyBriefCandidate(1, "a1", "Title 1", "Feed A", "https://a/1", 10L, "s1", true, false),
                DailyBriefCandidate(2, "a2", "Title 2", "Feed B", "https://b/2", 20L, "s2", true, false),
            )
        val raw =
            """
            以下是今日简报（格式 {示例}）：
            ```json
            {
              "headline": "苹果发布"Apple Intelligence"并更新"M5"芯片",
              "topics": [
                {
                  "category": "AI",
                  "title": "新模型支持"Alpha", "Beta"双模式",
                  "summary": "第一行包含"引用"与路径 C:\Users\demo 和 \(公式\)
            第二行包含换行和尾逗号。",
                  "articleIndices": [1, 2,],
                },
                {
                  "title": "结尾带引号"OK""
                  "summary": "缺少逗号也能解析。",
                  "article_indices": "[2]",
                },
              ],
            }
            ```
            希望有帮助 {end}
            """.trimIndent()

        val parsed = parseDailyBriefResponse(raw, candidates)

        assertNull(parsed.rawFallbackMarkdown)
        assertEquals("苹果发布\"Apple Intelligence\"并更新\"M5\"芯片", parsed.headline)
        assertEquals(2, parsed.topics.size)
        assertEquals("新模型支持\"Alpha\", \"Beta\"双模式", parsed.topics[0].title)
        assertTrue(parsed.topics[0].summary.contains("\n第二行"))
        assertEquals(listOf("a1", "a2"), parsed.topics[0].articleIds)
        assertEquals("结尾带引号\"OK\"", parsed.topics[1].title)
        assertEquals(listOf("a2"), parsed.topics[1].articleIds)
    }

    @Test
    fun parseDailyBriefResponse_salvagesTruncatedJsonAndHandlesWrapperAndDoubleEncoded() {
        val candidates =
            listOf(
                DailyBriefCandidate(1, "a1", "Title 1", "Feed A", "https://a/1", 10L, "s1", true, false),
                DailyBriefCandidate(2, "a2", "Title 2", "Feed B", "https://b/2", 20L, "s2", true, false),
            )

        // Truncated mid-key on topic 2 -> salvages headline + topic 1
        val truncatedMidKey =
            """
            {"headline":"今日焦点总览","topics":[{"category":"科技","title":"完整主题一","summary":"完整总结一。","articleIndices":[1]},{"title":"未完成主题二","sum
            """.trimIndent()
        val parsedMidKey = parseDailyBriefResponse(truncatedMidKey, candidates)
        assertNull(parsedMidKey.rawFallbackMarkdown)
        assertEquals("今日焦点总览", parsedMidKey.headline)
        assertEquals(1, parsedMidKey.topics.size)
        assertEquals("完整主题一", parsedMidKey.topics[0].title)
        assertEquals(listOf("a1"), parsedMidKey.topics[0].articleIds)

        // Truncated mid-string value -> auto-closes cleanly
        val truncatedMidValue =
            """
            {"headline":"今日要闻","topics":[{"title":"主题一","summary":"内容被截断到一半
            """.trimIndent()
        val parsedMidValue = parseDailyBriefResponse(truncatedMidValue, candidates)
        assertNull(parsedMidValue.rawFallbackMarkdown)
        assertEquals("今日要闻", parsedMidValue.headline)
        assertEquals(1, parsedMidValue.topics.size)
        assertEquals("内容被截断到一半", parsedMidValue.topics[0].summary)

        // Wrapped object
        val wrapped =
            """
            {"data":{"headline":"封装总览","items":[{"title":"封装主题","summary":"总结","indices":[2]}]}}
            """.trimIndent()
        val parsedWrapped = parseDailyBriefResponse(wrapped, candidates)
        assertNull(parsedWrapped.rawFallbackMarkdown)
        assertEquals("封装总览", parsedWrapped.headline)
        assertEquals(1, parsedWrapped.topics.size)
        assertEquals(listOf("a2"), parsedWrapped.topics[0].articleIds)

        // Double-encoded JSON string
        val doubleEncoded =
            "\"{\\\"headline\\\":\\\"双重转义\\\",\\\"topics\\\":[{\\\"title\\\":\\\"主题\\\",\\\"summary\\\":\\\"内容\\\",\\\"articleIndices\\\":[1]}]}\""
        val parsedDouble = parseDailyBriefResponse(doubleEncoded, candidates)
        assertNull(parsedDouble.rawFallbackMarkdown)
        assertEquals("双重转义", parsedDouble.headline)
        assertEquals(1, parsedDouble.topics.size)
    }

    @Test
    fun repairDailyBriefRecord_healsBrokenJsonFallbackAndPreservesPlainMarkdown() {
        val broken =
            DailyBriefRecord(
                cacheKey = "k-broken",
                dayKey = "2027-01-02",
                dateMillis = 1000L,
                scopeLabel = "全部",
                generatedAtMillis = 1000L,
                totalArticleCount = 2,
                analyzedArticleCount = 2,
                headline = "",
                topics = emptyList(),
                sourceArticles =
                    listOf(
                        DailyBriefSourceArticle("a1", "Art 1", "Feed 1", "https://example.com/1", 10L),
                        DailyBriefSourceArticle("a2", "Art 2", "Feed 2", "https://example.com/2", 20L),
                    ),
                rawFallbackMarkdown =
                    """{"headline":"恢复的"总览"","topics":[{"category":"AI","title":"恢复主题","summary":"恢复摘要","articleIndices":[2]}]}""",
            )
        val healed = repairDailyBriefRecord(broken)
        assertNull(healed.rawFallbackMarkdown)
        assertEquals("恢复的\"总览\"", healed.headline)
        assertEquals(1, healed.topics.size)
        assertEquals("恢复主题", healed.topics[0].title)
        assertEquals(listOf("a2"), healed.topics[0].articleIds)

        val plainFallback = broken.copy(rawFallbackMarkdown = "## 今日普通文本总结\n- 要点一")
        assertEquals(plainFallback, repairDailyBriefRecord(plainFallback))
    }
}
