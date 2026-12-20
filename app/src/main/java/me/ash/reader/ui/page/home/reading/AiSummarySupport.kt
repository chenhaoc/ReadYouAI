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
