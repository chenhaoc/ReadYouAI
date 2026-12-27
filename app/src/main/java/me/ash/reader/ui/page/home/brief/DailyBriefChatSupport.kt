package me.ash.reader.ui.page.home.brief

import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefTopic

const val DAILY_BRIEF_CHAT_MAX_BRIEF_CHARS = 16_000
const val DAILY_BRIEF_CHAT_MAX_FOCUS_SOURCES = 8
const val DAILY_BRIEF_CHAT_MAX_SOURCE_SNIPPET_CHARS = 600

enum class DailyBriefChatQuickAction {
    DeepDive,
    Background,
    Impact,
    CrossCheck,
}

data class DailyBriefChatFocus(
    val topicIndex: Int,
    val topic: DailyBriefTopic,
)

fun buildDailyBriefChatQuickQuestion(
    action: DailyBriefChatQuickAction,
    focus: DailyBriefChatFocus?,
): String {
    val base =
        when (action) {
            DailyBriefChatQuickAction.DeepDive -> "请深入剖析关键论据、潜在矛盾和容易被忽略的细节。"
            DailyBriefChatQuickAction.Background -> "请补充理解这些内容所需的前因后果与行业背景。"
            DailyBriefChatQuickAction.Impact -> "请分析这可能带来的后续影响以及值得关注的动向。"
            DailyBriefChatQuickAction.CrossCheck -> "请联网核查关键事实与最新进展，并指出是否有不同信源的说法差异。"
        }
    return if (focus != null) {
        "针对「${focus.topic.title}」，$base"
    } else {
        base
    }
}

fun buildDailyBriefChatContext(
    record: DailyBriefRecord,
    dateLabel: String,
    focus: DailyBriefChatFocus?,
    articleSnippetsById: Map<String, String>,
): Pair<String, String?> {
    val sourceById = record.sourceArticles.associateBy { it.articleId }
    val wholeBrief =
        buildString {
            appendLine("日期：$dateLabel")
            appendLine("范围：${record.displayScopeLabel()}")
            appendLine("统计：聚合 ${record.analyzedArticleCount}/${record.totalArticleCount} 篇")
            if (record.headline.isNotBlank()) {
                appendLine()
                appendLine("## 今日概览")
                appendLine(record.headline)
            }
            if (record.topics.isNotEmpty()) {
                appendLine()
                appendLine("## 核心话题")
                record.topics.forEachIndexed { idx, topic ->
                    val categoryPrefix =
                        topic.category?.takeIf { it.isNotBlank() }?.let { "[$it] " }.orEmpty()
                    appendLine()
                    appendLine("### ${idx + 1}. $categoryPrefix${topic.title}")
                    if (topic.summary.isNotBlank()) {
                        appendLine(topic.summary)
                    }
                    val refs = topic.articleIds.mapNotNull(sourceById::get)
                    if (refs.isNotEmpty()) {
                        appendLine("来源：" + refs.joinToString("；") { "${it.feedName}《${it.title}》" })
                    }
                }
            } else if (!record.rawFallbackMarkdown.isNullOrBlank()) {
                appendLine()
                appendLine(record.rawFallbackMarkdown.trim())
            }
        }.trim().take(DAILY_BRIEF_CHAT_MAX_BRIEF_CHARS)

    val focusSnippet =
        focus?.let { selected ->
            val number = "%02d".format(selected.topicIndex + 1)
            val categoryPrefix =
                selected.topic.category?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
            val refs =
                selected.topic.articleIds
                    .distinct()
                    .mapNotNull(sourceById::get)
                    .take(DAILY_BRIEF_CHAT_MAX_FOCUS_SOURCES)
            buildString {
                appendLine("聚焦话题 $number$categoryPrefix：${selected.topic.title}")
                if (selected.topic.summary.isNotBlank()) {
                    appendLine("话题摘要：${selected.topic.summary}")
                }
                if (refs.isNotEmpty()) {
                    appendLine()
                    appendLine("关联来源文章：")
                    refs.forEach { src ->
                        appendLine("- [${src.feedName}] ${src.title}")
                        if (src.link.isNotBlank()) {
                            appendLine("  链接：${src.link}")
                        }
                        val snippet =
                            articleSnippetsById[src.articleId]
                                ?.trim()
                                ?.take(DAILY_BRIEF_CHAT_MAX_SOURCE_SNIPPET_CHARS)
                                .orEmpty()
                        if (snippet.isNotBlank()) {
                            appendLine("  摘要：$snippet")
                        }
                    }
                }
            }.trim()
        }

    return wholeBrief to focusSnippet
}
