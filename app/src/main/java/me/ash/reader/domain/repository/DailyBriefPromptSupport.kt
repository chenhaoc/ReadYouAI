package me.ash.reader.domain.repository

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefTopic
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.net.openai.ChatMessage
import me.ash.reader.infrastructure.net.openai.stripThinkTags
import me.ash.reader.infrastructure.preference.TraditionalChineseConversionPreference
import me.ash.reader.ui.page.home.reading.extractAiSummaryPlainText

const val DAILY_BRIEF_MAX_CANDIDATES = 200
const val DAILY_BRIEF_MAX_TOTAL_CHARS = 60_000

fun resolveDailyBriefSnippetLimit(targetArticleCount: Int): Int =
    when {
        targetArticleCount <= 60 -> 260
        targetArticleCount <= 150 -> 160
        else -> 100
    }

fun resolveDailyBriefMaxTotalChars(maxArticles: Int): Int =
    maxOf(24_000, maxArticles * 300)

data class DailyBriefCandidate(
    val index: Int,
    val articleId: String,
    val title: String,
    val feedName: String,
    val link: String,
    val publishedAtMillis: Long,
    val snippet: String,
    val hasAiSummary: Boolean,
    val isPriority: Boolean,
)

data class ParsedDailyBrief(
    val headline: String,
    val topics: List<DailyBriefTopic>,
    val rawFallbackMarkdown: String? = null,
)

fun formatDailyBriefDayKey(date: Date): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(date)

fun buildDailyBriefCacheScopePrefix(
    accountId: Int,
    groupId: String?,
    feedId: String?,
    filterIndex: Int,
    searchContent: String?,
): String {
    val scope =
        listOf(
            "acc=$accountId",
            "g=${groupId.orEmpty()}",
            "f=${feedId.orEmpty()}",
            "flt=$filterIndex",
            "q=${searchContent?.trim().orEmpty()}",
        )
    return "${scope.joinToString("|")}|d="
}

fun buildDailyBriefCacheKey(
    accountId: Int,
    groupId: String?,
    feedId: String?,
    filterIndex: Int,
    searchContent: String?,
    dayKey: String,
): String =
    "${
        buildDailyBriefCacheScopePrefix(
            accountId = accountId,
            groupId = groupId,
            feedId = feedId,
            filterIndex = filterIndex,
            searchContent = searchContent,
        )
    }$dayKey"

data class ParsedDailyBriefCacheKey(
    val accountId: Int,
    val groupId: String?,
    val feedId: String?,
    val filterIndex: Int,
    val searchContent: String?,
    val dayKey: String,
)

fun parseDailyBriefCacheKey(cacheKey: String): ParsedDailyBriefCacheKey? {
    val daySeparatorIndex = cacheKey.lastIndexOf("|d=")
    if (daySeparatorIndex < 0) return null
    val dayKey = cacheKey.substring(daySeparatorIndex + 3)
    if (dayKey.isBlank()) return null

    val prefix = cacheKey.substring(0, daySeparatorIndex)
    if (!prefix.startsWith("acc=")) return null

    val gIndex = prefix.indexOf("|g=")
    if (gIndex < 0) return null
    val fIndex = prefix.indexOf("|f=", startIndex = gIndex + 3)
    if (fIndex < 0) return null
    val fltIndex = prefix.indexOf("|flt=", startIndex = fIndex + 3)
    if (fltIndex < 0) return null
    val qIndex = prefix.indexOf("|q=", startIndex = fltIndex + 5)
    if (qIndex < 0) return null

    val accountId = prefix.substring(4, gIndex).toIntOrNull() ?: return null
    val groupId = prefix.substring(gIndex + 3, fIndex).ifEmpty { null }
    val feedId = prefix.substring(fIndex + 3, fltIndex).ifEmpty { null }
    val filterIndex = prefix.substring(fltIndex + 5, qIndex).toIntOrNull() ?: return null
    val searchContent = prefix.substring(qIndex + 3).ifEmpty { null }

    return ParsedDailyBriefCacheKey(
        accountId = accountId,
        groupId = groupId,
        feedId = feedId,
        filterIndex = filterIndex,
        searchContent = searchContent,
        dayKey = dayKey,
    )
}

fun extractCachedDailyBriefDayKeysForScope(
    cachedKeys: Set<String>,
    scopePrefix: String,
): Set<String> =
    cachedKeys
        .mapNotNull { key ->
            if (key.startsWith(scopePrefix)) {
                key.removePrefix(scopePrefix).takeIf { it.isNotBlank() }
            } else {
                null
            }
        }
        .toSet()

fun selectDailyBriefCandidates(
    articles: List<ArticleWithFeed>,
    maxArticles: Int = DAILY_BRIEF_MAX_CANDIDATES,
    maxTotalChars: Int = DAILY_BRIEF_MAX_TOTAL_CHARS,
): List<DailyBriefCandidate> {
    if (articles.isEmpty() || maxArticles <= 0 || maxTotalChars <= 0) return emptyList()

    val deduplicated = articles.distinctBy { it.article.id }
    val buckets =
        listOf(
            deduplicated.filter {
                !it.article.highlightLabel.isNullOrBlank() || it.article.isStarred
            },
            deduplicated.filter {
                it.article.highlightLabel.isNullOrBlank() &&
                    !it.article.isStarred &&
                    it.article.isUnread &&
                    !it.article.aiSummary.isNullOrBlank()
            },
            deduplicated.filter {
                it.article.highlightLabel.isNullOrBlank() &&
                    !it.article.isStarred &&
                    it.article.isUnread &&
                    it.article.aiSummary.isNullOrBlank()
            },
            deduplicated.filter {
                it.article.highlightLabel.isNullOrBlank() &&
                    !it.article.isStarred &&
                    !it.article.isUnread
            },
        )

    val ordered = buckets.flatMap(::interleaveByFeed)
    val expectedCount = minOf(ordered.size, maxArticles)
    val snippetLimit = resolveDailyBriefSnippetLimit(expectedCount)
    val selected = mutableListOf<DailyBriefCandidate>()
    var totalChars = 0

    for (entry in ordered) {
        if (selected.size >= maxArticles) break
        val hasSummary = !entry.article.aiSummary.isNullOrBlank()
        val rawPlainSnippet =
            if (hasSummary) {
                extractAiSummaryPlainText(entry.article.aiSummary.orEmpty())
            } else {
                val shortPlain = extractAiSummaryPlainText(entry.article.shortDescription)
                if (shortPlain.length >= snippetLimit) {
                    shortPlain
                } else {
                    val bodyPlain = extractAiSummaryPlainText(entry.article.rawDescription)
                    if (bodyPlain.length > shortPlain.length) bodyPlain else shortPlain
                }
            }
        val cleanSnippet = rawPlainSnippet.take(snippetLimit).trim()
        val cleanTitle = entry.article.title.replace(Regex("\\s+"), " ").trim()
        val entryCost = cleanTitle.length + entry.feed.name.length + cleanSnippet.length + 24
        if (selected.isNotEmpty() && totalChars + entryCost > maxTotalChars) {
            break
        }
        selected +=
            DailyBriefCandidate(
                index = selected.size + 1,
                articleId = entry.article.id,
                title = cleanTitle.ifBlank { "(无标题)" },
                feedName = entry.feed.name.trim(),
                link = entry.article.link.trim(),
                publishedAtMillis = entry.article.date.time,
                snippet = cleanSnippet,
                hasAiSummary = hasSummary,
                isPriority =
                    !entry.article.highlightLabel.isNullOrBlank() || entry.article.isStarred,
            )
        totalChars += entryCost
    }

    return selected
}

private fun interleaveByFeed(articles: List<ArticleWithFeed>): List<ArticleWithFeed> {
    if (articles.size <= 1) return articles
    val queues =
        articles
            .sortedByDescending { it.article.date.time }
            .groupBy { it.feed.id }
            .values
            .map { ArrayDeque(it) }
            .toMutableList()
    val result = mutableListOf<ArticleWithFeed>()
    while (queues.isNotEmpty()) {
        val iterator = queues.iterator()
        while (iterator.hasNext()) {
            val queue = iterator.next()
            result += queue.removeFirst()
            if (queue.isEmpty()) {
                iterator.remove()
            }
        }
    }
    return result
}

val DEFAULT_AI_DAILY_BRIEF_PROMPT: String =
    """
    你是资深的科技与资讯编辑，擅长把同一天来自多个订阅源的文章聚类、去重并提炼成高密度日报。

    编辑原则：
    - 将报道同一事件或高度相似主题的文章合并为一个主题，避免重复刷屏。
    - 每个主题输出 2-3 句综合总结，合并多源事实与差异。
    - 优先保留信息量高、影响面大或标星/高亮的内容；过滤低价值水文。
    - 全程使用简体中文。
    """.trimIndent()

fun resolveAiDailyBriefPrompt(prompt: String): String =
    prompt.trim().ifEmpty { DEFAULT_AI_DAILY_BRIEF_PROMPT }

fun buildDailyBriefMessages(
    dateLabel: String,
    scopeLabel: String,
    candidates: List<DailyBriefCandidate>,
    customPrompt: String = "",
): List<ChatMessage> {
    val topicCountRange = if (candidates.size >= 80) "6 到 12 条" else "5 到 10 条"
    val editorialPrompt = resolveAiDailyBriefPrompt(customPrompt)
    val systemPrompt =
        """
        $editorialPrompt

        输出格式要求（系统强制约束，不可忽略）：
        - 必须只返回合法 JSON，不要包含 Markdown 代码块、解释、前言或多余文字。
        - JSON 格式严格为：
          {"headline":"一句话总览","topics":[{"category":"可选分类短词","title":"主题标题","summary":"综合总结","articleIndices":[1,3]}]}
        - 每个主题必须引用候选列表中的 1-based 数字编号 articleIndices，严禁编造不存在的编号或事实。

        默认参考（仅当上面的编辑要求未明确指定时适用；若上面已有明确要求，以上面要求为准）：
        - headline 约 25-50 字。
        - 主题数量控制在 $topicCountRange（如果候选文章较少，可按实际数量输出）。
        """.trimIndent()

    val userContent =
        buildString {
            appendLine("日期：$dateLabel")
            appendLine("范围：$scopeLabel")
            appendLine("候选文章（共 ${candidates.size} 篇）：")
            appendLine()
            candidates.forEach { candidate ->
                append("[${candidate.index}] ")
                if (candidate.isPriority) append("[重点] ")
                append("[${candidate.feedName}] ")
                append(candidate.title)
                if (candidate.snippet.isNotBlank()) {
                    append("\n摘要：")
                    append(candidate.snippet)
                }
                appendLine()
                appendLine()
            }
        }.trimEnd()

    return listOf(
        ChatMessage(role = "system", content = systemPrompt),
        ChatMessage(role = "user", content = userContent),
    )
}

fun parseDailyBriefResponse(
    rawContent: String,
    candidates: List<DailyBriefCandidate>,
): ParsedDailyBrief {
    val trimmed =
        if (rawContent.contains("<think", ignoreCase = true)) {
            stripThinkTags(rawContent)
        } else {
            rawContent.trim()
        }
    if (trimmed.isEmpty()) {
        return ParsedDailyBrief(headline = "", topics = emptyList(), rawFallbackMarkdown = null)
    }

    val byIndex = candidates.associateBy { it.index }
    val jsonCandidate = extractJsonObjectText(trimmed)
    if (jsonCandidate != null) {
        val parsed =
            runCatching {
                val rootElement = JsonParser.parseString(jsonCandidate)
                if (!rootElement.isJsonObject) return@runCatching null
                val root = rootElement.asJsonObject
                val headline = root.optString("headline").orEmpty()
                val topicsArray = root.optJsonArray("topics") ?: return@runCatching null
                val topics =
                    topicsArray.mapNotNull { element ->
                        runCatching {
                            if (!element.isJsonObject) return@runCatching null
                            val obj = element.asJsonObject
                            val title = obj.optString("title").orEmpty()
                            val summary = obj.optString("summary").orEmpty()
                            if (title.isEmpty() && summary.isEmpty()) return@runCatching null
                            val category =
                                obj.optString("category")?.takeIf { it.isNotEmpty() }
                            val articleIds =
                                obj.optIntList("articleIndices")
                                    .mapNotNull { idx -> byIndex[idx]?.articleId }
                                    .distinct()
                            DailyBriefTopic(
                                title = title.ifEmpty { summary.take(24) },
                                summary = summary,
                                category = category,
                                articleIds = articleIds,
                            )
                        }.getOrNull()
                    }
                if (topics.isEmpty()) {
                    null
                } else {
                    ParsedDailyBrief(
                        headline = headline,
                        topics = topics,
                        rawFallbackMarkdown = null,
                    )
                }
            }.getOrNull()
        if (parsed != null) return parsed
    }

    return ParsedDailyBrief(
        headline = "",
        topics = emptyList(),
        rawFallbackMarkdown = trimmed,
    )
}

private fun JsonObject.optString(key: String): String? {
    val element = get(key) ?: return null
    return element.extractCoercedString()
}

private fun JsonElement.extractCoercedString(): String? =
    when {
        isJsonNull -> null
        isJsonPrimitive -> runCatching { asString.trim() }.getOrNull()
        isJsonArray ->
            asJsonArray
                .mapNotNull { it.extractCoercedString()?.takeIf(String::isNotEmpty) }
                .joinToString(" / ")
                .trim()
                .takeIf(String::isNotEmpty)
        else -> null
    }

private fun JsonObject.optJsonArray(key: String): JsonArray? =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray

private fun JsonObject.optIntList(key: String): List<Int> {
    val element = get(key) ?: return emptyList()
    return when {
        element.isJsonNull -> emptyList()
        element.isJsonArray ->
            element.asJsonArray.mapNotNull { item ->
                if (!item.isJsonPrimitive) return@mapNotNull null
                runCatching { item.asInt }.getOrNull()
                    ?: runCatching { item.asString.trim().toIntOrNull() }.getOrNull()
            }
        element.isJsonPrimitive ->
            listOfNotNull(
                runCatching { element.asInt }.getOrNull()
                    ?: runCatching { element.asString.trim().toIntOrNull() }.getOrNull()
            )
        else -> emptyList()
    }
}

private fun extractJsonObjectText(raw: String): String? {
    val unfenced =
        raw
            .replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$"), "")
            .trim()
    val start = unfenced.indexOf('{')
    val end = unfenced.lastIndexOf('}')
    if (start < 0 || end <= start) return null
    return unfenced.substring(start, end + 1)
}

fun convertDailyBriefRecordForDisplay(
    record: DailyBriefRecord,
    mode: TraditionalChineseConversionPreference,
): DailyBriefRecord {
    if (mode == TraditionalChineseConversionPreference.Off) return record
    val titlesByFeed = record.sourceArticles.groupBy { it.feedName }
    val convertedSources =
        record.sourceArticles.map { src ->
            val samples =
                (listOf(src.title) + titlesByFeed[src.feedName].orEmpty().map { it.title } + src.feedName)
                    .distinct()
                    .toTypedArray()
            if (src.isTraditionalChinese || TraditionalChineseConverter.shouldConvert(*samples)) {
                src.copy(
                    title = TraditionalChineseConverter.convertPlainTextForced(src.title, mode),
                    feedName = TraditionalChineseConverter.convertPlainTextForced(src.feedName, mode),
                )
            } else {
                src
            }
        }
    val briefSamples =
        buildList {
            if (record.headline.isNotBlank()) add(record.headline)
            if (record.scopeLabel.isNotBlank()) add(record.scopeLabel)
            record.topics.forEach { topic ->
                if (topic.title.isNotBlank()) add(topic.title)
                if (topic.summary.isNotBlank()) add(topic.summary)
                topic.category?.takeIf { it.isNotBlank() }?.let(::add)
            }
            record.sourceArticles.forEach { src ->
                if (src.title.isNotBlank()) add(src.title)
                if (src.feedName.isNotBlank()) add(src.feedName)
            }
        }.distinct().toTypedArray()
    val hasTraditionalSource = record.sourceArticles.any { it.isTraditionalChinese }
    val shouldConvertBrief =
        hasTraditionalSource ||
            (briefSamples.isNotEmpty() && TraditionalChineseConverter.shouldConvert(*briefSamples))
    val convertBriefText: (String) -> String = { text ->
        if (shouldConvertBrief) {
            TraditionalChineseConverter.convertPlainTextForced(text, mode)
        } else {
            TraditionalChineseConverter.convertPlainText(text, mode)
        }
    }
    val convertedScopeLabel =
        if (record.scopeLabel.isNotBlank()) {
            convertBriefText(record.scopeLabel)
        } else {
            record.scopeLabel
        }
    val convertedHeadline =
        if (record.headline.isNotBlank()) {
            convertBriefText(record.headline)
        } else {
            record.headline
        }
    val convertedTopics =
        record.topics.map { topic ->
            topic.copy(
                title = convertBriefText(topic.title),
                summary = convertBriefText(topic.summary),
                category = topic.category?.let(convertBriefText),
            )
        }
    val convertedFallback =
        record.rawFallbackMarkdown?.let(convertBriefText)
    return record.copy(
        scopeLabel = convertedScopeLabel,
        headline = convertedHeadline,
        topics = convertedTopics,
        sourceArticles = convertedSources,
        rawFallbackMarkdown = convertedFallback,
    )
}

private fun sanitizeYamlQuoted(value: String): String =
    value
        .replace("\r", " ")
        .replace("\n", " ")
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")

private fun escapeMarkdownLinkLabel(label: String): String =
    label
        .replace("[", "\\[")
        .replace("]", "\\]")

private fun sanitizeMarkdownLinkUrl(url: String): String =
    url
        .replace(" ", "%20")
        .replace(")", "%29")

fun buildDailyBriefMarkdown(
    record: DailyBriefRecord,
    dateLabel: String,
    conversionMode: TraditionalChineseConversionPreference =
        TraditionalChineseConversionPreference.Off,
): String {
    val effectiveRecord =
        if (conversionMode == TraditionalChineseConversionPreference.Off) {
            record
        } else {
            convertDailyBriefRecordForDisplay(record, conversionMode)
        }
    val sourceById = effectiveRecord.sourceArticles.associateBy { it.articleId }
    val generatedText =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
            .format(Date(effectiveRecord.generatedAtMillis))
    return buildString {
        appendLine("---")
        appendLine("title: \"${sanitizeYamlQuoted("AI 每日简报 $dateLabel")}\"")
        appendLine("date: ${effectiveRecord.dayKey}")
        val displayScope = effectiveRecord.displayScopeLabel()
        appendLine("scope: \"${sanitizeYamlQuoted(displayScope)}\"")
        appendLine("generated: $generatedText")
        appendLine("tags:")
        appendLine("  - ReadYouAI")
        appendLine("  - DailyBrief")
        appendLine("---")
        appendLine()
        appendLine("# AI 每日简报 · $dateLabel")
        appendLine()
        appendLine(
            "> 范围：$displayScope · 聚合 ${effectiveRecord.analyzedArticleCount}/${effectiveRecord.totalArticleCount} 篇 · 生成于 $generatedText"
        )
        if (effectiveRecord.headline.isNotBlank()) {
            appendLine()
            appendLine("## 总览")
            appendLine()
            appendLine(effectiveRecord.headline)
        }
        if (effectiveRecord.topics.isNotEmpty()) {
            appendLine()
            appendLine("## 核心议题")
            effectiveRecord.topics.forEachIndexed { index, topic ->
                appendLine()
                val categoryPrefix =
                    topic.category?.takeIf { it.isNotBlank() }?.let { "[$it] " }.orEmpty()
                appendLine("### ${index + 1}. $categoryPrefix${topic.title}")
                appendLine()
                if (topic.summary.isNotBlank()) {
                    appendLine(topic.summary)
                }
                val refs = topic.articleIds.mapNotNull(sourceById::get)
                if (refs.isNotEmpty()) {
                    appendLine()
                    refs.forEach { src ->
                        val label = "${src.feedName} · ${src.title}"
                        if (src.link.isNotBlank()) {
                            appendLine(
                                "- [${escapeMarkdownLinkLabel(label)}](${sanitizeMarkdownLinkUrl(src.link)})"
                            )
                        } else {
                            appendLine("- $label")
                        }
                    }
                }
            }
        } else if (!effectiveRecord.rawFallbackMarkdown.isNullOrBlank()) {
            appendLine()
            appendLine(effectiveRecord.rawFallbackMarkdown.trim())
        }
    }.trimEnd() + "\n"
}

fun formatDailyBriefTtsDateLabel(
    dateMillis: Long,
    locale: Locale = Locale.getDefault(),
): String =
    SimpleDateFormat.getDateInstance(SimpleDateFormat.MEDIUM, locale).format(Date(dateMillis))

fun buildDailyBriefTtsHtml(
    record: DailyBriefRecord,
    dateLabel: String,
): String {
    val paragraphs = mutableListOf<String>()
    paragraphs += "${dateLabel}，${record.displayScopeLabel()}的 AI 聚合简报。"
    if (record.headline.isNotBlank()) {
        paragraphs += record.headline
    }
    if (record.topics.isNotEmpty()) {
        record.topics.forEachIndexed { index, topic ->
            val categoryPrefix = topic.category?.takeIf { it.isNotBlank() }?.let { "$it，" }.orEmpty()
            paragraphs += "第 ${index + 1} 条，${categoryPrefix}${topic.title}。${topic.summary}"
        }
    } else if (!record.rawFallbackMarkdown.isNullOrBlank()) {
        paragraphs += record.rawFallbackMarkdown.replace(Regex("[#*>`]+"), " ").trim()
    }
    return paragraphs
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(separator = "") { text ->
            val escaped =
                text
                    .replace("&", "&amp;")
                    .replace("<", "&lt;")
                    .replace(">", "&gt;")
            "<p>$escaped</p>"
        }
}
