package me.ash.reader.ui.page.home.reading

import me.ash.reader.domain.repository.AiSummaryRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiValueScoreSupportTest {

    @Test
    fun parseAiSummaryWithValueScore_extractsScoreAndReasonAndStripsTags() {
        val raw =
            """
            第一段核心事实摘要。

            第二段关键影响说明。

            [[VALUE_SCORE: 5]]
            [[VALUE_REASON: 一手架构深挖，含完整压测数据]]
            """.trimIndent()

        val parsed = parseAiSummaryWithValueScore(raw)
        assertEquals("第一段核心事实摘要。\n\n第二段关键影响说明。", parsed.summary)
        assertEquals(5, parsed.valueScore)
        assertEquals("一手架构深挖，含完整压测数据", parsed.valueReason)
    }

    @Test
    fun parseAiSummaryWithValueScore_handlesFullWidthColonAndFractionFormat() {
        val raw = "核心摘要。\n[[VALUE_SCORE：4/5]]\n[[VALUE_REASON：实战经验详实]]"

        val parsed = parseAiSummaryWithValueScore(raw)
        assertEquals("核心摘要。", parsed.summary)
        assertEquals(4, parsed.valueScore)
        assertEquals("实战经验详实", parsed.valueReason)
    }

    @Test
    fun parseAiSummaryWithValueScore_gracefullyDegradesWithoutScoreTags() {
        val raw = "这是一段普通摘要，没有附加评分标签。"

        val parsed = parseAiSummaryWithValueScore(raw)
        assertEquals(raw, parsed.summary)
        assertNull(parsed.valueScore)
        assertNull(parsed.valueReason)
    }

    @Test
    fun buildSummaryMessages_includesCustomCriteriaOnlyWhenEnabled() {
        val repository = AiSummaryRepository()

        val disabled =
            repository.buildSummaryMessages(
                prompt = DEFAULT_AI_SUMMARIZATION_PROMPT,
                articleContent = "<p>Hello world</p>",
                enableValueScore = false,
                valueScoreCriteria = "只看芯片架构",
            )
        assertFalse(disabled.first().content.contains("VALUE_SCORE"))

        val enabled =
            repository.buildSummaryMessages(
                prompt = DEFAULT_AI_SUMMARIZATION_PROMPT,
                articleContent = "<p>Hello world</p>",
                enableValueScore = true,
                valueScoreCriteria = "重点关注芯片架构与编译器优化",
            )
        assertTrue(enabled.first().content.contains("[[VALUE_SCORE:"))
        assertTrue(enabled.first().content.contains("重点关注芯片架构与编译器优化"))
    }

    @Test
    fun resolveAiValueScoreCriteria_fallsBackToDefaultWhenBlank() {
        assertEquals(DEFAULT_AI_VALUE_SCORE_CRITERIA, resolveAiValueScoreCriteria("   "))
        assertEquals("自定义标准", resolveAiValueScoreCriteria("  自定义标准  "))
    }
}
