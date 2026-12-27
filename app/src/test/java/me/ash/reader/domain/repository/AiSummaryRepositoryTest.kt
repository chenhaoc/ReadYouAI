package me.ash.reader.domain.repository

import me.ash.reader.infrastructure.net.ApiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSummaryRepositoryTest {

    private val repository = AiSummaryRepository()

    @Test
    fun parseRecommendedArticleIds_readsPlainJson() {
        val ids = repository.parseRecommendedArticleIds("{\"articleIds\":[\"a1\",\"a2\"]}")

        assertEquals(listOf("a1", "a2"), ids)
    }

    @Test
    fun parseRecommendedArticleIds_readsFencedJson() {
        val ids =
            repository.parseRecommendedArticleIds(
                """
                ```json
                {"articleIds":["a1","a2"]}
                ```
                """.trimIndent(),
            )

        assertEquals(listOf("a1", "a2"), ids)
    }

    @Test
    fun buildCommuteBriefRecommendationMessages_containsCandidateAndJsonRules() {
        val messages =
            repository.buildCommuteBriefRecommendationMessages(
                prompt = "请从候选文章中挑选更值得收听的文章。",
                targetDurationMinutes = 30,
                candidates =
                    listOf(
                        CommuteBriefRecommendationCandidate(
                            articleId = "a1",
                            title = "重要科技新闻",
                            feedName = "Tech Feed",
                            publishedAt = "2026-04-24 08:12",
                            summary = "这是一条值得通勤收听的摘要。",
                            estimatedDurationMinutes = 3,
                        )
                    ),
            )

        assertTrue(messages.first().content.contains("请从候选文章中挑选更值得收听的文章。"))
        assertTrue(messages.first().content.contains("目标总时长约 30 分钟"))
        assertTrue(messages.first().content.contains("只输出 JSON"))
        assertTrue(messages.first().content.contains("articleIds"))
        assertTrue(messages.last().content.contains("id: a1"))
        assertTrue(messages.last().content.contains("重要科技新闻"))
    }

    @Test
    fun buildSummaryMessages_preservesCustomPromptWithoutConflictingOverrides() {
        val messages =
            repository.buildSummaryMessages(
                prompt = "请用一段话总结，严格控制在 200 字以内。",
                articleContent = "示例文章内容",
            )

        val systemPrompt = messages.first().content
        assertTrue(systemPrompt.contains("请用一段话总结，严格控制在 200 字以内。"))
        assertTrue(systemPrompt.contains("严格遵守上面的摘要要求"))
        assertTrue(systemPrompt.contains("不要编造"))
        assertFalse(systemPrompt.contains("最多 4 段"))
        assertFalse(systemPrompt.contains("每段只写 1 到 2 句"))
        assertFalse(systemPrompt.contains("发生了什么、关键事实、为什么值得关注"))
    }

    @Test
    fun buildSummaryMessages_stripsHtmlNoiseFromArticleContent() {
        val htmlMessages =
            repository.buildSummaryMessages(
                prompt = "总结重点",
                articleContent = "<style>.a{}</style><script>x()</script><p>第一段</p><p>第二段</p>",
            )
        val plainMessages =
            repository.buildSummaryMessages(
                prompt = "总结重点",
                articleContent = "纯文本正文内容",
            )

        assertEquals("第一段 第二段", htmlMessages.last().content)
        assertEquals("纯文本正文内容", plainMessages.last().content)
    }

    @Test
    fun validateSummaryContent_rejectsBlankContent() {
        val result = repository.validateSummaryContent(" \n\t ")

        assertTrue(result is ApiResult.BizError)
        assertEquals(
            "Empty summary returned from API",
            (result as ApiResult.BizError).exception.message,
        )
    }

    @Test
    fun validateSummaryContent_returnsNonBlankContentUnchanged() {
        val content = "  Summary content  "

        val result = repository.validateSummaryContent(content)

        assertEquals(ApiResult.Success(content), result)
    }

    @Test
    fun buildConnectionTestThinkingConfig_disablesThinkingForDeepSeekOnly() {
        assertEquals(
            "disabled",
            repository.buildConnectionTestThinkingConfig("https://api.deepseek.com")?.type,
        )
        assertEquals(
            "disabled",
            repository.buildConnectionTestThinkingConfig("https://api.deepseek.com/")?.type,
        )
        assertNull(repository.buildConnectionTestThinkingConfig("https://api.openai.com/v1"))
    }

    @Test
    fun validateSummaryContent_stripsThinkTagsBeforeReturning() {
        val result = repository.validateSummaryContent("<think>先分析重点</think>\n\n最终摘要内容")

        assertEquals(ApiResult.Success("最终摘要内容"), result)
    }

    @Test
    fun validateSummaryContent_rejectsUnclosedThinkTagOnlyContent() {
        val result = repository.validateSummaryContent("<think>思考未结束")

        assertTrue(result is ApiResult.BizError)
        assertEquals(
            "Empty summary returned from API",
            (result as ApiResult.BizError).exception.message,
        )
    }

    @Test
    fun parseRecommendedArticleIds_stripsThinkTagsBeforeParsingJson() {
        val ids =
            repository.parseRecommendedArticleIds(
                """
                <think>{"articleIds":["wrong"]}</think>
                ```json
                {"articleIds":["a1","a2"]}
                ```
                """.trimIndent(),
            )

        assertEquals(listOf("a1", "a2"), ids)
    }
}
