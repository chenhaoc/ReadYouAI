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
        shortDescription: String = "",
        aiSummary: String? = null,
    ): ArticleFlowItem.Article =
        ArticleFlowItem.Article(
            ArticleWithFeed(
                article =
                    Article(
                        id = id,
                        date = Date(baseTime - offsetMinutes * 60_000L),
                        title = title,
                        rawDescription = "",
                        shortDescription = shortDescription,
                        aiSummary = aiSummary,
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
    fun `clusters rewritten bilingual and chinese tech news via entity anchors and series versions`() {
        val items =
            listOf(
                // Strong entity + model anchor diluted by Chinese 2-grams
                articleItem("gpt1", "f1", "源A", "OpenAI 推出 GPT-5.2 模型，编程与推理能力大幅提升 - IT之家"),
                articleItem("gpt2", "f2", "源B", "OpenAI 正式发布 GPT-5.2：主打代码生成和深度思考 | 36氪", offsetMinutes = 5),
                // Bilingual MacBook Air M5 rewrite
                articleItem("mac1", "f3", "源C", "苹果发布搭载 M5 芯片的新款 MacBook Air，起售价 8999 元", offsetMinutes = 10),
                articleItem("mac2", "f4", "源D", "新款 MacBook Air 来了：升级 M5 处理器，国行 8999 元起", offsetMinutes = 12),
                // Non-version numbers (price / year / battery) must NOT block clustering
                articleItem("mi1", "f5", "源E", "小米 15 Ultra 影像旗舰发布：搭载骁龙 8 至尊版，售价 6499 元起", offsetMinutes = 20),
                articleItem("mi2", "f6", "源F", "2026款小米15 Ultra 实测：主打徕卡影像与 6000mAh 电池", offsetMinutes = 25),
                // Pure Chinese rewritten headline
                articleItem("byd1", "f7", "源G", "比亚迪发布全新兆瓦闪充技术，充电五分钟续航四百公里", offsetMinutes = 30),
                articleItem("byd2", "f8", "源H", "比亚迪兆瓦闪充亮相：5分钟补能400公里", offsetMinutes = 35),
                // Single model anchor + CJK overlap
                articleItem("hw1", "f9", "源I", "华为鸿蒙智行尊界S800技术发布会定档下周", offsetMinutes = 40),
                articleItem("hw2", "f10", "源J", "余承东预告尊界S800核心黑科技，下周揭晓", offsetMinutes = 45),
            )
        val plan = buildFlowTopicClusterPlan(items)
        assertEquals(listOf("gpt2"), plan.foldedMembers("gpt1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("mac2"), plan.foldedMembers("mac1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("mi2"), plan.foldedMembers("mi1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("byd2"), plan.foldedMembers("byd1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("hw2"), plan.foldedMembers("hw1").map { it.articleWithFeed.article.id })
    }

    @Test
    fun `clusters gray-zone rewritten headlines when summary shares concrete event details`() {
        val items =
            listOf(
                articleItem(
                    id = "nv1",
                    feedId = "f1",
                    feedName = "源A",
                    title = "英伟达发布全新数据中心方案",
                    shortDescription = "<p>英伟达今日正式公布 Blackwell Ultra GPU 与新一代 NVLink 机柜互联架构，面向万卡集群推理场景。</p>",
                ),
                articleItem(
                    id = "nv2",
                    feedId = "f2",
                    feedName = "源B",
                    title = "黄仁勋揭晓英伟达 AI 算力新架构",
                    offsetMinutes = 15,
                    shortDescription = "在最新演讲中，黄仁勋展示了基于 Blackwell Ultra 与 NVLink 互联的算力方案，大幅提升集群推理效率。",
                ),
            )
        val plan = buildFlowTopicClusterPlan(items)
        assertEquals(setOf("nv2"), plan.hiddenDuplicateIds)
        assertEquals(listOf("nv2"), plan.foldedMembers("nv1").map { it.articleWithFeed.article.id })
    }

    @Test
    fun `never folds same feed across date headers digest titles disjoint series versions or unrelated headlines`() {
        val items =
            listOf(
                // Same feed duplicate
                articleItem("s1", "f1", "源A", "华为发布 Mate 70 Pro 搭载全新鸿蒙系统"),
                articleItem("s2", "f1", "源A", "华为发布 Mate 70 Pro 搭载全新鸿蒙系统", offsetMinutes = 5),
                // Disjoint series versions: iPhone 16 vs 17
                articleItem("v1", "f2", "源B", "苹果发布 iPhone 16 Pro 旗舰手机正式开售", offsetMinutes = 8),
                articleItem("v2", "f3", "源C", "苹果发布 iPhone 17 Pro 旗舰手机正式开售", offsetMinutes = 9),
                // Disjoint series versions: M4 vs M5
                articleItem("m1", "f11", "源K", "苹果发布 MacBook Air M4 笔记本电脑", offsetMinutes = 10),
                articleItem("m2", "f12", "源L", "苹果发布 MacBook Air M5 笔记本电脑", offsetMinutes = 11),
                // Disjoint series versions: GPT-4o vs GPT-5
                articleItem("g1", "f13", "源M", "OpenAI 发布 GPT-4o 多模态模型", offsetMinutes = 12),
                articleItem("g2", "f14", "源N", "OpenAI 发布 GPT-5 多模态模型", offsetMinutes = 13),
                // Same brand, different events
                articleItem("hw_upd", "f15", "源O", "华为鸿蒙系统更新推送，优化续航表现", offsetMinutes = 14),
                articleItem("ap_earn", "f16", "源P", "苹果发布新季度财报，营收超预期", offsetMinutes = 15),
                articleItem("ap_india", "f17", "源Q", "苹果宣布将在印度扩建新工厂", offsetMinutes = 16),
                articleItem("oa_fund", "f18", "源R", "OpenAI 宣布融资 400 亿美元", offsetMinutes = 17),
                articleItem("oa_sdk", "f19", "源S", "OpenAI 推出全新开发者工具套件", offsetMinutes = 18),
                // Digest boilerplate
                articleItem("d1", "f4", "源D", "科技早报：今日 AI 行业动态汇总", offsetMinutes = 19),
                articleItem("d2", "f5", "源E", "科技早报：今日 AI 行业动态汇总", offsetMinutes = 20),
                // Unrelated headline
                articleItem("u1", "f6", "源F", "SpaceX 完成星舰第六次轨道试飞回收助推器", offsetMinutes = 21),
                // Date boundary (exact match with s1 from different feed, must NOT fold across Date header)
                ArticleFlowItem.Date(date = "昨天", showSpacer = true),
                articleItem("y1", "f7", "源G", "华为发布 Mate 70 Pro 搭载全新鸿蒙系统", offsetMinutes = 30),
            )
        val plan = buildFlowTopicClusterPlan(items)
        assertFalse("s2" in plan.hiddenDuplicateIds)
        assertFalse("v2" in plan.hiddenDuplicateIds)
        assertFalse("m2" in plan.hiddenDuplicateIds)
        assertFalse("g2" in plan.hiddenDuplicateIds)
        assertFalse("hw_upd" in plan.hiddenDuplicateIds)
        assertFalse("ap_india" in plan.hiddenDuplicateIds)
        assertFalse("oa_sdk" in plan.hiddenDuplicateIds)
        assertFalse("d2" in plan.hiddenDuplicateIds)
        assertFalse("u1" in plan.hiddenDuplicateIds)
        assertFalse("y1" in plan.hiddenDuplicateIds)
        assertTrue(plan.hiddenDuplicateIds.isEmpty())
    }
}
