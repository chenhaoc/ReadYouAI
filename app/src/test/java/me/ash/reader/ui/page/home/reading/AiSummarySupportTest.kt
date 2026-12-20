package me.ash.reader.ui.page.home.reading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import me.ash.reader.ui.page.adaptive.ReadingUiState

class AiSummarySupportTest {

    @Test
    fun resolveAiSummarizationPromptFallsBackToDefaultWhenBlank() {
        assertEquals(
            DEFAULT_AI_SUMMARIZATION_PROMPT,
            resolveAiSummarizationPrompt(""),
        )
        assertEquals(
            DEFAULT_AI_SUMMARIZATION_PROMPT,
            resolveAiSummarizationPrompt("   "),
        )
    }

    @Test
    fun resolveAiSummarizationPromptKeepsCustomPrompt() {
        assertEquals(
            "custom prompt",
            resolveAiSummarizationPrompt("custom prompt"),
        )
    }

    @Test
    fun shouldAutoSummarizeRequiresFeedOptInAndEligibleUiState() {
        val eligibleState = ReadingUiState(hasAutoAiSummaryAttempted = false, aiSummary = null)
        val ineligibleState = ReadingUiState(hasAutoAiSummaryAttempted = true, aiSummary = null)

        assertTrue(shouldAutoSummarize(feedAutoSummary = true, state = eligibleState))
        assertFalse(shouldAutoSummarize(feedAutoSummary = false, state = eligibleState))
        assertFalse(shouldAutoSummarize(feedAutoSummary = true, state = ineligibleState))
    }

    @Test
    fun isArticleTooShortDetectsShortPlainTextAndMediaHeavyHtml() {
        assertTrue(isArticleTooShortForAiSummary(""))
        assertTrue(isArticleTooShortForAiSummary("一句很短的动态"))
        val mediaOnlyHtml =
            """
            <p>看看这个视频</p>
            <img src="https://example.com/very/long/path/image_with_lots_of_query_params.png?token=${"a".repeat(200)}" />
            <video src="https://example.com/video.mp4" poster="https://example.com/poster.jpg"></video>
            """.trimIndent()
        assertTrue(isArticleTooShortForAiSummary(mediaOnlyHtml))
    }

    @Test
    fun isArticleTooShortAllowsNormalChineseAndEnglishArticles() {
        val chineseNewsFlash = "<p>${"这是一段约两百字的快讯正文内容用于测试默认阈值是否会拦截短快讯。".repeat(7)}</p>"
        val chineseBody = "<p>${"这是一段足够长的中文新闻正文内容用于测试摘要阈值。".repeat(25)}</p>"
        val englishBody =
            "<p>${"This is a reasonably detailed English news paragraph intended to cross the minimum threshold for generating a concise summary. ".repeat(11)}</p>"

        assertTrue(isArticleTooShortForAiSummary(chineseNewsFlash))
        assertFalse(isArticleTooShortForAiSummary(chineseBody))
        assertFalse(isArticleTooShortForAiSummary(englishBody))
    }

    @Test
    fun isArticleTooShortRespectsCustomThresholdAndUnlimited() {
        val shortChinese = "<p>${"测试正文".repeat(60)}</p>" // 240 CJK chars => 480 weighted

        assertTrue(isArticleTooShortForAiSummary(shortChinese, minWeightedChars = 600))
        assertFalse(isArticleTooShortForAiSummary(shortChinese, minWeightedChars = 400))
        assertFalse(isArticleTooShortForAiSummary("很短", minWeightedChars = 0))
    }

    @Test
    fun isArticleTooShortIgnoresScriptAndStyleTags() {
        val html =
            """
            <style>${".body { color: #333; margin: 12px; } ".repeat(20)}</style>
            <script>${"console.log('tracking payload'); ".repeat(20)}</script>
            <p>正文只有这一句话。</p>
            """.trimIndent()

        assertTrue(isArticleTooShortForAiSummary(html))
        assertEquals("正文只有这一句话。", extractAiSummaryPlainText(html))
    }

    @Test
    fun readingUiStateTooShortShowsCardAndDisablesAutoSummary() {
        val state =
            ReadingUiState(
                aiSummary = null,
                isAiSummaryArticleTooShort = true,
                shouldRenderAiSummaryInline = true,
                hasAutoAiSummaryAttempted = false,
            )

        assertTrue(state.isAiSummaryVisible)
        assertFalse(state.shouldAutoGenerateAiSummary)
        assertFalse(shouldAutoSummarize(feedAutoSummary = true, state = state))
    }
}
