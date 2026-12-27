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
    fun `clusters rewritten news by shared keyword nouns hyphenated models and compatible versions`() {
        val items =
            listOf(
                // Hyphenated vs spaced model names
                articleItem("ds1", "f1", "源A", "DeepSeek-R1 满血版今日迎来重大优化"),
                articleItem("ds2", "f2", "源B", "腾讯元宝接入 DeepSeek R1，思考速度提升", offsetMinutes = 3),
                articleItem("cl1", "f3", "源C", "Anthropic 发布 Claude-3.7 编程助手"),
                articleItem("cl2", "f4", "源D", "Claude 3.7 深度实测：代码重构能力惊人", offsetMinutes = 5),
                articleItem("qw1", "f5", "源E", "阿里 Qwen2.5-Max 权重全面开源"),
                articleItem("qw2", "f6", "源F", "Qwen 2.5 部署教程与基准跑分", offsetMinutes = 7),
                // Compatible major/minor versions
                articleItem("ios1", "f7", "源G", "苹果推送 iOS 18.2 正式版更新"),
                articleItem("ios2", "f8", "源H", "iOS 18 重磅新特性解读", offsetMinutes = 9),
                articleItem("gpt1", "f9", "源I", "OpenAI 推出 GPT-5.2 模型，编程与推理能力大幅提升 - IT之家"),
                articleItem("gpt2", "f10", "源J", "OpenAI GPT-5 实测：主打代码生成和深度思考 | 36氪", offsetMinutes = 11),
                // Non-version numbers must NOT block clustering
                articleItem("mi1", "f11", "源K", "小米 15 Ultra 影像旗舰发布：搭载骁龙 8 至尊版，售价 6499 元起", offsetMinutes = 15),
                articleItem("mi2", "f12", "源L", "2026款小米15 Ultra 实测：主打徕卡影像与 6000mAh 电池", offsetMinutes = 17),
                // Pure Chinese keyword-noun matching
                articleItem("car1", "f13", "源M", "雷军回应小米汽车产能问题：工厂已开启双班倒", offsetMinutes = 20),
                articleItem("car2", "f14", "源N", "小米汽车交付周期拉长，雷军解释扩产进展", offsetMinutes = 22),
                articleItem("rb1", "f15", "源O", "宇树机器人春晚后爆火，订单排到年底", offsetMinutes = 24),
                articleItem("rb2", "f16", "源P", "宇树科技人形机器人供不应求，日租金破万", offsetMinutes = 26),
                articleItem("ty1", "f17", "源Q", "阿里通义千问开源新一代编程模型", offsetMinutes = 28),
                articleItem("ty2", "f18", "源R", "通义千问代码方案对标顶尖闭源", offsetMinutes = 30),
                articleItem("byd1", "f19", "源S", "比亚迪发布全新兆瓦闪充技术，充电五分钟续航四百公里", offsetMinutes = 32),
                articleItem("byd2", "f20", "源T", "比亚迪兆瓦闪充亮相：5分钟补能400公里", offsetMinutes = 34),
                articleItem("hw1", "f21", "源U", "华为鸿蒙智行尊界S800技术发布会定档下周", offsetMinutes = 36),
                articleItem("hw2", "f22", "源V", "余承东预告尊界S800核心黑科技，下周揭晓", offsetMinutes = 38),
            )
        val plan = buildFlowTopicClusterPlan(items)
        assertEquals(listOf("ds2"), plan.foldedMembers("ds1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("cl2"), plan.foldedMembers("cl1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("qw2"), plan.foldedMembers("qw1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("ios2"), plan.foldedMembers("ios1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("gpt2"), plan.foldedMembers("gpt1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("mi2"), plan.foldedMembers("mi1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("car2"), plan.foldedMembers("car1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("rb2"), plan.foldedMembers("rb1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("ty2"), plan.foldedMembers("ty1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("byd2"), plan.foldedMembers("byd1").map { it.articleWithFeed.article.id })
        assertEquals(listOf("hw2"), plan.foldedMembers("hw1").map { it.articleWithFeed.article.id })
    }

    @Test
    fun `clusters single title keyword when summary shares concrete event keywords`() {
        val items =
            listOf(
                articleItem(
                    id = "nv1",
                    feedId = "f1",
                    feedName = "源A",
                    title = "英伟达发布全新数据中心方案",
                    shortDescription = "IT之家 12 月 27 日消息，<p>英伟达今日正式公布 Blackwell Ultra GPU 与新一代 NVLink 机柜互联架构。</p>",
                ),
                articleItem(
                    id = "nv2",
                    feedId = "f2",
                    feedName = "源B",
                    title = "黄仁勋揭晓英伟达 AI 算力新架构",
                    offsetMinutes = 15,
                    shortDescription = "最新演讲展示了基于 Blackwell Ultra 与 NVLink 互联的算力方案，大幅提升推理效率。",
                ),
            )
        val plan = buildFlowTopicClusterPlan(items)
        assertEquals(setOf("nv2"), plan.hiddenDuplicateIds)
        assertEquals(listOf("nv2"), plan.foldedMembers("nv1").map { it.articleWithFeed.article.id })
    }

    @Test
    fun `never folds same feed across date headers digest titles disjoint series versions or single-brand unrelated events`() {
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
                // Single brand, unrelated stories
                articleItem("hw_rd", "f15", "源O", "华为公布年度研发投入数据", offsetMinutes = 14),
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
        assertFalse("hw_rd" in plan.hiddenDuplicateIds)
        assertFalse("ap_india" in plan.hiddenDuplicateIds)
        assertFalse("oa_sdk" in plan.hiddenDuplicateIds)
        assertFalse("d2" in plan.hiddenDuplicateIds)
        assertFalse("u1" in plan.hiddenDuplicateIds)
        assertFalse("y1" in plan.hiddenDuplicateIds)
        assertTrue(plan.hiddenDuplicateIds.isEmpty())
    }
}
