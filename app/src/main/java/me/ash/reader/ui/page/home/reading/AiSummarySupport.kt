package me.ash.reader.ui.page.home.reading

import me.ash.reader.ui.page.adaptive.ReadingUiState
import org.jsoup.Jsoup

const val MIN_AI_SUMMARY_WEIGHTED_CHARS = 1000

val DEFAULT_AI_SUMMARIZATION_PROMPT =
    """
    请用简体中文写一份适合快速阅读的结构化摘要，按 3 到 4 个短段落输出，每段聚焦一个重点，每段 1 到 2 句。

    先说明发生了什么，再补充关键事实，然后说明为什么值得关注；如果还有必要，再补充后续变化、争议或不确定性。

    要求表达清楚、信息密度高、避免重复，不要写成流水账。
    """.trimIndent()

val DEFAULT_AI_VALUE_SCORE_CRITERIA =
    """
    优先高分（4~5 分）：一手原创深度分析、关键技术/产品/行业突破、包含可复用的经验或扎实数据。
    中等分数（3 分）：正常资讯更新、常规教程或有一定信息量的行业动态。
    低分降权（1~2 分）：标题党、纯营销软文、重复转载快讯、缺乏实质信息的水文。
    """.trimIndent()

data class AiValueScoreTemplate(
    val id: String,
    val criteria: String,
)

val AI_VALUE_SCORE_TEMPLATES =
    listOf(
        AiValueScoreTemplate(
            id = "general",
            criteria = DEFAULT_AI_VALUE_SCORE_CRITERIA,
        ),
        AiValueScoreTemplate(
            id = "ai_engineering",
            criteria =
                """
                高关注（4~5 分）：AI 模型架构与推理优化、Agent 工程实践、芯片/底层系统、硬核开源项目与实战踩坑复盘。
                中等（3 分）：主流框架常规版本更新、行业通用工具评测。
                降权（1~2 分）：纯概念炒作、套壳工具软广、无技术细节的融资快讯或情绪化水文。
                """.trimIndent(),
        ),
        AiValueScoreTemplate(
            id = "tech_business",
            criteria =
                """
                高关注（4~5 分）：深度商业模式拆解、头部科技公司战略与财报洞察、产业链关键变化、有数据支撑的趋势研究。
                中等（3 分）：常规新品发布、一般性行业新闻。
                降权（1~2 分）：公关通稿、八卦花边、重复报道的常规快讯。
                """.trimIndent(),
        ),
    )

fun resolveAiValueScoreCriteria(criteria: String): String =
    criteria.trim().ifBlank { DEFAULT_AI_VALUE_SCORE_CRITERIA }

data class ParsedAiSummaryWithScore(
    val summary: String,
    val valueScore: Int? = null,
    val valueReason: String? = null,
)

private val valueScoreTagRegex =
    Regex("""(?im)^\s*\[\[\s*VALUE_SCORE\s*[:：]\s*([1-5])(?:\s*/\s*5)?\s*]]\s*$""")
private val valueReasonTagRegex =
    Regex("""(?im)^\s*\[\[\s*VALUE_REASON\s*[:：]\s*(.+?)\s*]]\s*$""")
private val inlineValueScoreTagRegex =
    Regex("""(?i)\[\[\s*VALUE_SCORE\s*[:：]\s*([1-5])(?:\s*/\s*5)?\s*]]""")
private val inlineValueReasonTagRegex =
    Regex("""(?i)\[\[\s*VALUE_REASON\s*[:：]\s*([^\]]+?)\s*]]""")

fun parseAiSummaryWithValueScore(raw: String): ParsedAiSummaryWithScore {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ParsedAiSummaryWithScore(summary = "")

    var score: Int? = null
    var reason: String? = null

    valueScoreTagRegex.findAll(trimmed).lastOrNull()?.let { match ->
        score = match.groupValues[1].toIntOrNull()?.coerceIn(1, 5)
    }
    if (score == null) {
        inlineValueScoreTagRegex.findAll(trimmed).lastOrNull()?.let { match ->
            score = match.groupValues[1].toIntOrNull()?.coerceIn(1, 5)
        }
    }

    valueReasonTagRegex.findAll(trimmed).lastOrNull()?.let { match ->
        reason = match.groupValues[1].trim().takeIf { it.isNotBlank() }?.take(60)
    }
    if (reason == null) {
        inlineValueReasonTagRegex.findAll(trimmed).lastOrNull()?.let { match ->
            reason = match.groupValues[1].trim().takeIf { it.isNotBlank() }?.take(60)
        }
    }

    val cleanedSummary =
        trimmed
            .replace(valueScoreTagRegex, "")
            .replace(valueReasonTagRegex, "")
            .replace(inlineValueScoreTagRegex, "")
            .replace(inlineValueReasonTagRegex, "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    return ParsedAiSummaryWithScore(
        summary = cleanedSummary.ifBlank { trimmed },
        valueScore = score,
        valueReason = if (score != null) reason else null,
    )
}

fun resolveAiSummarizationPrompt(prompt: String): String =
    prompt.ifBlank { DEFAULT_AI_SUMMARIZATION_PROMPT }

fun shouldAutoSummarize(feedAutoSummary: Boolean, state: ReadingUiState): Boolean =
    feedAutoSummary && state.shouldAutoGenerateAiSummary

fun extractAiSummaryPlainText(content: String): String {
    if (content.isBlank()) return ""
    val document = Jsoup.parseBodyFragment(content)
    document.select("script, style").remove()
    return document.body().text().replace(Regex("\\s+"), " ").trim()
}

fun aiSummaryWeightedTextLength(content: String): Int {
    val plainText = extractAiSummaryPlainText(content)
    var weight = 0
    for (ch in plainText) {
        if (ch.isWhitespace()) continue
        weight += if (isCjkIdeograph(ch)) 2 else 1
    }
    return weight
}

fun isArticleTooShortForAiSummary(
    content: String,
    minWeightedChars: Int = MIN_AI_SUMMARY_WEIGHTED_CHARS,
): Boolean = minWeightedChars > 0 && aiSummaryWeightedTextLength(content) < minWeightedChars

private fun isCjkIdeograph(ch: Char): Boolean =
    ch in '\u4E00'..'\u9FFF' ||
        ch in '\u3400'..'\u4DBF' ||
        ch in '\uF900'..'\uFAFF'
