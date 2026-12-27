package me.ash.reader.ui.page.home.brief

import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefSourceArticle
import me.ash.reader.domain.model.ai.DailyBriefTopic
import me.ash.reader.infrastructure.android.DailyBriefChatCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyBriefChatSupportTest {

    private fun sampleRecord(): DailyBriefRecord {
        val sources =
            (1..10).map { i ->
                DailyBriefSourceArticle(
                    articleId = "a$i",
                    title = "文章标题 $i",
                    feedName = "源 $i",
                    link = "https://example.com/$i",
                    publishedAtMillis = i * 1000L,
                )
            }
        val topic =
            DailyBriefTopic(
                title = "AI 终端芯片竞争加剧",
                summary = "多家厂商发布新一代端侧 NPU。",
                category = "硬件",
                articleIds = sources.map { it.articleId },
            )
        return DailyBriefRecord(
            cacheKey = "acc=1|g=|f=|flt=2|q=|d=2026-12-27",
            dayKey = "2026-12-27",
            dateMillis = 1_766_800_000_000L,
            scopeLabel = "全局 · 全部",
            generatedAtMillis = 1_766_800_000_000L,
            totalArticleCount = 50,
            analyzedArticleCount = 40,
            headline = "今日焦点集中在端侧 AI 与开源模型。",
            topics = listOf(topic),
            sourceArticles = sources,
        )
    }

    @Test
    fun `buildDailyBriefChatContext handles whole brief and focused topic with source limits`() {
        val record = sampleRecord()
        val (wholeContext, wholeFocus) =
            buildDailyBriefChatContext(
                record = record,
                dateLabel = "2026年12月27日",
                focus = null,
                articleSnippetsById = emptyMap(),
            )
        assertTrue(wholeContext.contains("今日焦点集中在端侧 AI 与开源模型。"))
        assertTrue(wholeContext.contains("AI 终端芯片竞争加剧"))
        assertNull(wholeFocus)

        val (filteredContext, _) =
            buildDailyBriefChatContext(
                record = record.copy(sourceFilterLabel = "仅 2 分组"),
                dateLabel = "2026年12月27日",
                focus = null,
                articleSnippetsById = emptyMap(),
            )
        assertTrue(filteredContext.contains("范围：全局 · 全部 · 仅 2 分组"))

        val snippets =
            (1..10).associate { i ->
                "a$i" to ("摘要内容$i-" + "x".repeat(700))
            }
        val (_, topicFocus) =
            buildDailyBriefChatContext(
                record = record,
                dateLabel = "2026年12月27日",
                focus = DailyBriefChatFocus(topicIndex = 0, topic = record.topics.first()),
                articleSnippetsById = snippets,
            )
        assertNotNull(topicFocus)
        val focusText = topicFocus!!
        assertTrue(focusText.contains("聚焦话题 01 · 硬件：AI 终端芯片竞争加剧"))
        assertTrue(focusText.contains("摘要内容8-"))
        assertTrue(!focusText.contains("摘要内容9-"))
        assertTrue(focusText.length < 8 * 800)
    }

    @Test
    fun `buildDailyBriefChatQuickQuestion prefixes focused topic title`() {
        val whole = buildDailyBriefChatQuickQuestion(DailyBriefChatQuickAction.DeepDive, null)
        assertTrue(!whole.startsWith("针对「"))

        val topic = sampleRecord().topics.first()
        val focused =
            buildDailyBriefChatQuickQuestion(
                action = DailyBriefChatQuickAction.CrossCheck,
                focus = DailyBriefChatFocus(topicIndex = 0, topic = topic),
            )
        assertTrue(focused.startsWith("针对「AI 终端芯片竞争加剧」，"))
        assertTrue(focused.contains("联网核查"))
    }

    @Test
    fun `dailyBriefChatCodec supports roundtrip lru eviction and clear`() {
        val (s1, m1) =
            DailyBriefChatCodec.appendMessage(
                existing = emptyList(),
                cacheKey = "k1",
                role = "user",
                content = "你好",
                nowMillis = 100L,
                maxSessions = 2,
                maxMessagesPerSession = 2,
            )
        val (s2, _) =
            DailyBriefChatCodec.appendMessage(
                existing = s1,
                cacheKey = "k1",
                role = "assistant",
                content = "你好！",
                nowMillis = 200L,
                maxSessions = 2,
                maxMessagesPerSession = 2,
            )
        val (s3, _) =
            DailyBriefChatCodec.appendMessage(
                existing = s2,
                cacheKey = "k1",
                role = "user",
                content = "第三条",
                nowMillis = 300L,
                maxSessions = 2,
                maxMessagesPerSession = 2,
            )
        assertEquals(2, s3.first().messages.size)
        assertEquals(1L, m1.id)
        assertEquals("第三条", s3.first().messages.last().content)

        val (s4, _) =
            DailyBriefChatCodec.appendMessage(
                existing = s3,
                cacheKey = "k2",
                role = "user",
                content = "会话2",
                nowMillis = 400L,
                maxSessions = 2,
            )
        val (s5, _) =
            DailyBriefChatCodec.appendMessage(
                existing = s4,
                cacheKey = "k3",
                role = "user",
                content = "会话3",
                nowMillis = 500L,
                maxSessions = 2,
            )
        val decoded = DailyBriefChatCodec.decode(DailyBriefChatCodec.encode(s5))
        assertEquals(listOf("k3", "k2"), decoded.map { it.cacheKey })

        val cleared = DailyBriefChatCodec.clearSession(decoded, "k2")
        assertEquals(listOf("k3"), cleared.map { it.cacheKey })
    }
}
