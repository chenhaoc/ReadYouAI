package me.ash.reader.ui.page.home.flow

import java.util.Date
import me.ash.reader.domain.model.article.Article
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.feed.Feed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlowTopicClusterEngineTest {

    private val baseTime = 1_766_800_000_000L

    private fun articleItem(
        id: String,
        feedId: String,
        feedName: String,
        title: String,
        link: String = "https://$feedId.example.com/$id",
        offsetMinutes: Long = 0L,
    ): ArticleFlowItem.Article =
        ArticleFlowItem.Article(
            ArticleWithFeed(
                article =
                    Article(
                        id = id,
                        date = Date(baseTime - offsetMinutes * 60_000L),
                        title = title,
                        rawDescription = "",
                        shortDescription = "",
                        link = link,
                        feedId = feedId,
                        accountId = 1,
                    ),
                feed =
                    Feed(
                        id = feedId,
                        name = feedName,
                        url = "https://$feedId.example.com/rss",
                        groupId = "g1",
                        accountId = 1,
                    ),
            )
        )

    @Test
    fun `canonicalizeArticleUrl strips protocol www mobile fragment trailing slash and tracking params`() {
        val a =
            canonicalizeArticleUrl("https://www.example.com/news/12345/?utm_source=rss&b=2&utm_campaign=x#top")
        val b = canonicalizeArticleUrl("http://m.example.com/news/12345?ref=feed&b=2")
        assertEquals("example.com/news/12345?b=2", a)
        assertEquals(a, b)
    }

    @Test
    fun `clusters articles across feeds sharing canonical url`() {
        val items =
            listOf(
                articleItem("a1", "f1", "源A", "完全不同的标题甲", link = "https://www.news.com/p/999?utm_source=a"),
                articleItem("a2", "f2", "源B", "完全不同的标题乙", link = "https://news.com/p/999/#sec", offsetMinutes = 10),
            )
        val plan = buildFlowTopicClusterPlan(items)
        assertEquals(setOf("a2"), plan.hiddenDuplicateIds)
        assertEquals(listOf("a2"), plan.foldedMembers("a1").map { it.articleWithFeed.article.id })
        assertEquals(listOf(1), plan.foldedMembers("a1").map { it.pagingIndex })
    }

    @Test
    fun `clusters similar chinese and english headlines across feeds and supports normalizer`() {
        val items =
            listOf(
                articleItem("zh1", "f1", "IT之家", "【快讯】OpenAI 正式发布新一代推理模型 o3 性能大幅提升"),
                articleItem("zh2", "f2", "少数派", "OpenAI 发布新一代推理模型 o3，性能大幅提升", offsetMinutes = 15),
                articleItem("zh3", "f3", "科技新报", "OpenAI 發布新一代推理模型 o3 效能大幅提升", offsetMinutes = 25),
                articleItem("en1", "f4", "The Verge", "Apple announces MacBook Air with M4 chip and lower starting price", offsetMinutes = 30),
                articleItem("en2", "f5", "TechCrunch", "Apple unveils new MacBook Air with M4 chip and lower price", offsetMinutes = 45),
            )
        val normalizer: (String) -> String = { text ->
            text.replace("發布", "发布").replace("效能", "性能")
        }
        val plan = buildFlowTopicClusterPlan(items, titleNormalizer = normalizer)
        assertEquals(setOf("zh2", "zh3", "en2"), plan.hiddenDuplicateIds)
        assertEquals(listOf("zh2", "zh3"), plan.foldedMembers("zh1").map { it.articleWithFeed.article.id })
        assertEquals(listOf(1, 2), plan.foldedMembers("zh1").map { it.pagingIndex })
        assertEquals(listOf("en2"), plan.foldedMembers("en1").map { it.articleWithFeed.article.id })
    }

    @Test
    fun `never folds same feed across date headers digest titles disjoint versions or unrelated headlines`() {
        val items =
            listOf(
                // Same feed duplicate
                articleItem("s1", "f1", "源A", "华为发布 Mate 70 Pro 搭载全新鸿蒙系统"),
                articleItem("s2", "f1", "源A", "华为发布 Mate 70 Pro 搭载全新鸿蒙系统", offsetMinutes = 5),
                // Disjoint version numbers
                articleItem("v1", "f2", "源B", "苹果发布 iPhone 16 Pro 旗舰手机正式开售", offsetMinutes = 8),
                articleItem("v2", "f3", "源C", "苹果发布 iPhone 17 Pro 旗舰手机正式开售", offsetMinutes = 9),
                // Digest boilerplate
                articleItem("d1", "f4", "源D", "科技早报：今日 AI 行业动态汇总", offsetMinutes = 10),
                articleItem("d2", "f5", "源E", "科技早报：今日 AI 行业动态汇总", offsetMinutes = 11),
                // Unrelated headline
                articleItem("u1", "f6", "源F", "SpaceX 完成星舰第六次轨道试飞回收助推器", offsetMinutes = 12),
                // Date boundary (exact match with s1 from different feed, must NOT fold across Date header)
                ArticleFlowItem.Date(date = "昨天", showSpacer = true),
                articleItem("y1", "f7", "源G", "华为发布 Mate 70 Pro 搭载全新鸿蒙系统", offsetMinutes = 30),
            )
        val plan = buildFlowTopicClusterPlan(items)
        assertFalse("s2" in plan.hiddenDuplicateIds)
        assertFalse("v2" in plan.hiddenDuplicateIds)
        assertFalse("d2" in plan.hiddenDuplicateIds)
        assertFalse("u1" in plan.hiddenDuplicateIds)
        assertFalse("y1" in plan.hiddenDuplicateIds)
        assertTrue(plan.hiddenDuplicateIds.isEmpty())
    }
}
