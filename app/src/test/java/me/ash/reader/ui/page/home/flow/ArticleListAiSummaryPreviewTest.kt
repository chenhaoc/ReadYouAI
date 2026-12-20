package me.ash.reader.ui.page.home.flow

import me.ash.reader.infrastructure.preference.FlowArticleListAiSummaryPreference
import me.ash.reader.infrastructure.preference.FlowArticleListDescPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleListAiSummaryPreviewTest {

    @Test
    fun preferenceDefaultsToReplaceDescAndMapsValues() {
        assertSame(
            FlowArticleListAiSummaryPreference.ReplaceDesc,
            FlowArticleListAiSummaryPreference.default,
        )
        assertEquals(
            listOf(0, 1, 2),
            FlowArticleListAiSummaryPreference.values.map { it.value },
        )
        assertSame(FlowArticleListAiSummaryPreference.Off, FlowArticleListAiSummaryPreference.fromValue(0))
        assertSame(FlowArticleListAiSummaryPreference.ReplaceDesc, FlowArticleListAiSummaryPreference.fromValue(1))
        assertSame(FlowArticleListAiSummaryPreference.SeparateLine, FlowArticleListAiSummaryPreference.fromValue(2))
        assertSame(FlowArticleListAiSummaryPreference.default, FlowArticleListAiSummaryPreference.fromValue(99))
    }

    @Test
    fun formatFlowAiSummaryPreviewStripsMarkdownAndCollapsesWhitespace() {
        val raw =
            """
            # 重点摘要
            - **第一点**：参考 [公告原文](https://example.com/post)
            
            `关键指标` 提升 20%。
            """.trimIndent()

        assertEquals(
            "重点摘要 第一点：参考 公告原文 关键指标 提升 20%。",
            formatFlowAiSummaryPreview(raw),
        )
        assertNull(formatFlowAiSummaryPreview("   \n  "))
        assertNull(formatFlowAiSummaryPreview(null))
    }

    @Test
    fun resolveFlowCardSummaryDisplayHandlesAllThreeModes() {
        val off =
            resolveFlowCardSummaryDisplay(
                mode = FlowArticleListAiSummaryPreference.Off,
                descPreference = FlowArticleListDescPreference.SHORT,
                shortDescription = "原导语",
                aiSummary = "AI 摘要内容",
            )
        assertEquals("原导语", off.descriptionText)
        assertFalse(off.isDescriptionAiSummary)
        assertNull(off.separateAiSummaryText)

        val replace =
            resolveFlowCardSummaryDisplay(
                mode = FlowArticleListAiSummaryPreference.ReplaceDesc,
                descPreference = FlowArticleListDescPreference.SHORT,
                shortDescription = "原导语",
                aiSummary = "**AI 摘要内容**",
            )
        assertEquals("AI 摘要内容", replace.descriptionText)
        assertTrue(replace.isDescriptionAiSummary)
        assertNull(replace.separateAiSummaryText)

        val replaceWhenDescNone =
            resolveFlowCardSummaryDisplay(
                mode = FlowArticleListAiSummaryPreference.ReplaceDesc,
                descPreference = FlowArticleListDescPreference.NONE,
                shortDescription = "原导语",
                aiSummary = "AI 摘要内容",
            )
        assertFalse(replaceWhenDescNone.isDescriptionAiSummary)
        assertNull(replaceWhenDescNone.separateAiSummaryText)

        val separate =
            resolveFlowCardSummaryDisplay(
                mode = FlowArticleListAiSummaryPreference.SeparateLine,
                descPreference = FlowArticleListDescPreference.NONE,
                shortDescription = "原导语",
                aiSummary = "AI 摘要内容",
            )
        assertEquals("原导语", separate.descriptionText)
        assertFalse(separate.isDescriptionAiSummary)
        assertEquals("AI 摘要内容", separate.separateAiSummaryText)
    }
}
