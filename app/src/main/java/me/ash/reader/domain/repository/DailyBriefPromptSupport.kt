package me.ash.reader.domain.repository

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.stream.JsonReader
import java.io.StringReader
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
    val stripped =
        if (rawContent.contains("<think", ignoreCase = true)) {
            stripThinkTags(rawContent)
        } else {
            rawContent.trim()
        }
    val trimmed =
        stripped.lastIndexOf("</think>", ignoreCase = true)
            .takeIf { it >= 0 }
            ?.let { idx -> stripped.substring(idx + "</think>".length).trim().ifEmpty { stripped } }
            ?: stripped
    if (trimmed.isEmpty()) {
        return ParsedDailyBrief(headline = "", topics = emptyList(), rawFallbackMarkdown = null)
    }

    val byIndex = candidates.associateBy { it.index }
    val jsonCandidates = extractJsonCandidates(trimmed)
    for (candidate in jsonCandidates) {
        val parsed = tryParseDailyBriefJson(candidate, byIndex)
        if (parsed != null) return parsed
    }

    return ParsedDailyBrief(
        headline = "",
        topics = emptyList(),
        rawFallbackMarkdown = trimmed,
    )
}

fun repairDailyBriefRecord(record: DailyBriefRecord): DailyBriefRecord {
    if (record.topics.isNotEmpty()) return record
    val fallback = record.rawFallbackMarkdown?.trim().orEmpty()
    if (fallback.isEmpty() || !looksLikeDailyBriefJson(fallback)) return record
    val candidates =
        record.sourceArticles.mapIndexed { idx, source ->
            DailyBriefCandidate(
                index = idx + 1,
                articleId = source.articleId,
                title = source.title,
                feedName = source.feedName,
                link = source.link,
                publishedAtMillis = source.publishedAtMillis,
                snippet = "",
                hasAiSummary = false,
                isPriority = false,
            )
        }
    val parsed = parseDailyBriefResponse(fallback, candidates)
    if (!parsed.rawFallbackMarkdown.isNullOrBlank()) return record
    if (parsed.topics.isEmpty() && parsed.headline.isBlank()) return record
    return record.copy(
        headline = parsed.headline,
        topics = parsed.topics,
        rawFallbackMarkdown = null,
    )
}

private fun looksLikeDailyBriefJson(raw: String): Boolean {
    if (!raw.contains('{')) return false
    return raw.contains("\"headline\"", ignoreCase = true) ||
        raw.contains("\"topics\"", ignoreCase = true) ||
        raw.contains("\"articleIndices\"", ignoreCase = true) ||
        raw.contains("\\\"headline\\\"", ignoreCase = true) ||
        raw.contains("\\\"topics\\\"", ignoreCase = true)
}

private val CODE_FENCE_BLOCK_REGEX = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
private val DIGITS_REGEX = Regex("\\d+")
private val WRAPPER_OBJECT_KEYS = listOf("brief", "dailyBrief", "daily_brief", "data", "result", "response", "output")
private val HEADLINE_KEYS = listOf("headline", "overview", "summary_headline", "daily_headline")
private val TOPICS_KEYS = listOf("topics", "items", "sections", "briefs", "highlights")
private val TITLE_KEYS = listOf("title", "topic", "heading")
private val SUMMARY_KEYS = listOf("summary", "content", "description", "detail")
private val CATEGORY_KEYS = listOf("category", "tag", "label")
private val ARTICLE_INDEX_KEYS = listOf("articleIndices", "article_indices", "indices", "articleIds", "articles")

private fun extractJsonCandidates(raw: String): List<String> {
    val candidates = linkedSetOf<String>()

    // 1. Markdown fenced code blocks anywhere in the response (tolerates prose before/after).
    val fencedMatches =
        CODE_FENCE_BLOCK_REGEX
            .findAll(raw)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() && (it.contains('{') || it.contains('[')) }
            .toList()
    fencedMatches
        .sortedByDescending { scoreJsonCandidate(it) }
        .forEach { candidates += it }

    val unfenced =
        raw
            .replace(Regex("^```(?:json)?\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s*```$"), "")
            .trim()

    // 2. Double-encoded JSON string (e.g. "{\"headline\":...}").
    if (unfenced.startsWith('"') && unfenced.endsWith('"') && unfenced.contains('{')) {
        candidates += unfenced
    }

    // 3. Balanced top-level JSON objects scanned with string awareness.
    extractBalancedJsonObjects(unfenced)
        .sortedByDescending { scoreJsonCandidate(it) }
        .forEach { candidates += it }

    // 4. Slice anchored around the nearest '{' before "headline"/"topics" (handles preamble with '{' and truncation).
    val keyIdx =
        listOf("\"headline\"", "\"topics\"", "\"items\"", "\"sections\"")
            .mapNotNull { key -> unfenced.indexOf(key, ignoreCase = true).takeIf { it >= 0 } }
            .minOrNull()
    if (keyIdx != null) {
        val anchorStart = unfenced.lastIndexOf('{', startIndex = keyIdx)
        if (anchorStart >= 0) {
            val end = unfenced.lastIndexOf('}')
            if (end > anchorStart) {
                candidates += unfenced.substring(anchorStart, end + 1)
            }
            candidates += unfenced.substring(anchorStart)
        }
    }

    // 5. Broad fallback from first '{' to last '}' (or to EOF if truncated).
    val firstBrace = unfenced.indexOf('{')
    if (firstBrace >= 0) {
        val lastBrace = unfenced.lastIndexOf('}')
        if (lastBrace > firstBrace) {
            candidates += unfenced.substring(firstBrace, lastBrace + 1)
        }
        candidates += unfenced.substring(firstBrace)
    } else if (unfenced.startsWith('[')) {
        candidates += unfenced
    }

    return candidates.toList()
}

private fun scoreJsonCandidate(candidate: String): Int {
    var score = candidate.length.coerceAtMost(10_000)
    if (candidate.contains("\"topics\"", ignoreCase = true)) score += 100_000
    if (candidate.contains("\"headline\"", ignoreCase = true)) score += 50_000
    if (candidate.contains("\"articleIndices\"", ignoreCase = true)) score += 25_000
    return score
}

private fun extractBalancedJsonObjects(raw: String): List<String> {
    val results = mutableListOf<String>()
    var inString = false
    var escaped = false
    var depth = 0
    var start = -1
    for (i in raw.indices) {
        val c = raw[i]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                inString = false
            }
            continue
        }
        when (c) {
            '"' -> inString = true
            '{' -> {
                if (depth == 0) start = i
                depth++
            }
            '}' -> {
                if (depth > 0) {
                    depth--
                    if (depth == 0 && start >= 0) {
                        results += raw.substring(start, i + 1)
                        start = -1
                    }
                }
            }
        }
    }
    return results
}

private fun tryParseDailyBriefJson(
    candidate: String,
    byIndex: Map<Int, DailyBriefCandidate>,
): ParsedDailyBrief? {
    // Stage 1: strict Gson parse (zero overhead / zero mutation on valid JSON).
    parseJsonElementStrict(candidate)?.let { element ->
        extractDailyBriefFromElement(element, byIndex)?.let { return it }
    }

    // Stage 2: repair common LLM JSON defects (unescaped quotes, raw newlines, trailing commas, bad escapes) + lenient reader.
    val repaired = repairMalformedJson(candidate)
    parseJsonElementLenient(repaired)?.let { element ->
        extractDailyBriefFromElement(element, byIndex)?.let { return it }
    }

    // Stage 3: auto-close truncated JSON string / brackets.
    val closed = closeTruncatedJson(repaired)
    if (closed != repaired) {
        parseJsonElementLenient(closed)?.let { element ->
            extractDailyBriefFromElement(element, byIndex)?.let { return it }
        }
    }

    // Stage 4: salvage headline + all complete topic objects when truncated mid-topic.
    val salvaged = salvageTruncatedDailyBriefJson(repaired)
    if (salvaged != null) {
        parseJsonElementLenient(salvaged)?.let { element ->
            extractDailyBriefFromElement(element, byIndex)?.let { return it }
        }
    }

    return null
}

private fun parseJsonElementStrict(raw: String): JsonElement? =
    runCatching { JsonParser.parseString(raw) }.getOrNull()

private fun parseJsonElementLenient(raw: String): JsonElement? =
    runCatching {
        val reader = JsonReader(StringReader(raw))
        reader.isLenient = true
        JsonParser.parseReader(reader)
    }.getOrNull()

private fun extractDailyBriefFromElement(
    rawElement: JsonElement,
    byIndex: Map<Int, DailyBriefCandidate>,
    unwrapDepth: Int = 0,
): ParsedDailyBrief? {
    if (rawElement.isJsonPrimitive && rawElement.asJsonPrimitive.isString && unwrapDepth < 2) {
        val nestedText = rawElement.asString.trim()
        if (nestedText.startsWith('{') || nestedText.startsWith('[')) {
            val nested = parseJsonElementStrict(nestedText) ?: parseJsonElementLenient(repairMalformedJson(nestedText))
            if (nested != null) {
                return extractDailyBriefFromElement(nested, byIndex, unwrapDepth + 1)
            }
        }
        return null
    }

    if (rawElement.isJsonArray) {
        val topics = parseTopicsArray(rawElement.asJsonArray, byIndex)
        return if (topics.isNotEmpty()) {
            ParsedDailyBrief(headline = "", topics = topics, rawFallbackMarkdown = null)
        } else {
            null
        }
    }

    if (!rawElement.isJsonObject) return null
    val root = unwrapBriefObject(rawElement.asJsonObject)
    val headline = root.optFirstString(HEADLINE_KEYS).orEmpty()
    val topicsArray = root.optFirstJsonArray(TOPICS_KEYS)
    if (topicsArray != null) {
        val topics = parseTopicsArray(topicsArray, byIndex)
        if (topics.isNotEmpty()) {
            return ParsedDailyBrief(
                headline = headline,
                topics = topics,
                rawFallbackMarkdown = null,
            )
        }
        if (headline.isNotBlank()) {
            return ParsedDailyBrief(
                headline = headline,
                topics = emptyList(),
                rawFallbackMarkdown = null,
            )
        }
    }
    return null
}

private fun unwrapBriefObject(root: JsonObject): JsonObject {
    if (root.optFirstJsonArray(TOPICS_KEYS) != null) return root
    for (wrapperKey in WRAPPER_OBJECT_KEYS) {
        val nested = root.getIgnoreCase(wrapperKey)
        if (nested != null && nested.isJsonObject) {
            return nested.asJsonObject
        }
    }
    return root
}

private fun parseTopicsArray(
    topicsArray: JsonArray,
    byIndex: Map<Int, DailyBriefCandidate>,
): List<DailyBriefTopic> =
    topicsArray.mapNotNull { element ->
        runCatching {
            if (!element.isJsonObject) return@runCatching null
            val obj = element.asJsonObject
            val title = obj.optFirstString(TITLE_KEYS).orEmpty()
            val summary = obj.optFirstString(SUMMARY_KEYS).orEmpty()
            if (title.isEmpty() && summary.isEmpty()) return@runCatching null
            val category = obj.optFirstString(CATEGORY_KEYS)?.takeIf { it.isNotEmpty() }
            val articleIds =
                obj.optFirstIntList(ARTICLE_INDEX_KEYS)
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

private data class JsonContainerFrame(
    val kind: Char,
    var expectingValue: Boolean = false,
)

internal fun repairMalformedJson(raw: String): String {
    val out = StringBuilder(raw.length + 32)
    val stack = ArrayDeque<JsonContainerFrame>()
    var inString = false
    var i = 0
    while (i < raw.length) {
        val c = raw[i]
        if (inString) {
            when (c) {
                '\\' -> {
                    val next = raw.getOrNull(i + 1)
                    if (next == null) {
                        i++
                    } else if (next in "\"\\/bfnrt") {
                        out.append('\\').append(next)
                        i += 2
                    } else if (next == 'u' && i + 5 < raw.length && raw.substring(i + 2, i + 6).all(::isHexDigit)) {
                        out.append(raw, i, i + 6)
                        i += 6
                    } else if (next == '\'') {
                        out.append('\'')
                        i += 2
                    } else {
                        out.append("\\\\").append(next)
                        i += 2
                    }
                }
                '\n' -> {
                    out.append("\\n")
                    i++
                }
                '\r' -> {
                    if (raw.getOrNull(i + 1) != '\n') {
                        out.append("\\n")
                    }
                    i++
                }
                '\t' -> {
                    out.append("\\t")
                    i++
                }
                '"' -> {
                    val nextIdx = nextNonWhitespaceIndex(raw, i + 1)
                    val nextChar = if (nextIdx < raw.length) raw[nextIdx] else null
                    val frame = stack.lastOrNull()
                    val isRealClose: Boolean
                    var insertMissingComma = false

                    if (nextChar == null) {
                        isRealClose = true
                    } else if (frame == null) {
                        isRealClose = nextChar == ':' || nextChar == ',' || nextChar == '}' || nextChar == ']'
                    } else if (frame.kind == '{' && !frame.expectingValue) {
                        isRealClose = nextChar == ':'
                    } else if (frame.kind == '{' && frame.expectingValue) {
                        when (nextChar) {
                            '}' -> isRealClose = true
                            ',' -> {
                                val afterCommaIdx = nextNonWhitespaceIndex(raw, nextIdx + 1)
                                val afterComma = if (afterCommaIdx < raw.length) raw[afterCommaIdx] else null
                                isRealClose =
                                    afterComma == null ||
                                        afterComma == '}' ||
                                        looksLikeNextObjectKey(raw, afterCommaIdx)
                            }
                            '"' -> {
                                val hasNewlineBetween = raw.substring(i + 1, nextIdx).any { it == '\n' || it == '\r' }
                                if (hasNewlineBetween && looksLikeNextObjectKey(raw, nextIdx)) {
                                    isRealClose = true
                                    insertMissingComma = true
                                } else {
                                    isRealClose = false
                                }
                            }
                            else -> isRealClose = false
                        }
                    } else {
                        // Inside JSON array
                        when (nextChar) {
                            ']' -> isRealClose = true
                            ',' -> {
                                val afterCommaIdx = nextNonWhitespaceIndex(raw, nextIdx + 1)
                                val afterComma = if (afterCommaIdx < raw.length) raw[afterCommaIdx] else null
                                isRealClose =
                                    afterComma == null ||
                                        afterComma == ']' ||
                                        afterComma in "\"{[-0123456789tfn"
                            }
                            else -> isRealClose = false
                        }
                    }

                    if (isRealClose) {
                        out.append('"')
                        inString = false
                        if (insertMissingComma) {
                            out.append(',')
                            if (frame?.kind == '{') frame.expectingValue = false
                        }
                    } else {
                        out.append("\\\"")
                    }
                    i++
                }
                else -> {
                    out.append(if (c.code < 0x20) ' ' else c)
                    i++
                }
            }
            continue
        }

        when (c) {
            '"' -> {
                out.append('"')
                inString = true
            }
            '{' -> {
                out.append('{')
                stack.addLast(JsonContainerFrame('{', expectingValue = false))
            }
            '[' -> {
                out.append('[')
                stack.addLast(JsonContainerFrame('[', expectingValue = true))
            }
            ':' -> {
                out.append(':')
                stack.lastOrNull()?.takeIf { it.kind == '{' }?.let { it.expectingValue = true }
            }
            ',' -> {
                val nextIdx = nextNonWhitespaceIndex(raw, i + 1)
                val nextChar = if (nextIdx < raw.length) raw[nextIdx] else null
                if (nextChar != null && nextChar != '}' && nextChar != ']') {
                    out.append(',')
                    stack.lastOrNull()?.takeIf { it.kind == '{' }?.let { it.expectingValue = false }
                }
            }
            '}' -> {
                out.append('}')
                if (stack.lastOrNull()?.kind == '{') stack.removeLast()
                val nextIdx = nextNonWhitespaceIndex(raw, i + 1)
                val nextChar = if (nextIdx < raw.length) raw[nextIdx] else null
                val parent = stack.lastOrNull()
                if (parent?.kind == '[' && nextChar == '{') {
                    out.append(',')
                } else if (parent?.kind == '{' && nextChar == '"' && looksLikeNextObjectKey(raw, nextIdx)) {
                    out.append(',')
                    parent.expectingValue = false
                }
            }
            ']' -> {
                out.append(']')
                if (stack.lastOrNull()?.kind == '[') stack.removeLast()
                val nextIdx = nextNonWhitespaceIndex(raw, i + 1)
                val nextChar = if (nextIdx < raw.length) raw[nextIdx] else null
                val parent = stack.lastOrNull()
                if (parent?.kind == '{' && nextChar == '"' && looksLikeNextObjectKey(raw, nextIdx)) {
                    out.append(',')
                    parent.expectingValue = false
                }
            }
            else -> out.append(c)
        }
        i++
    }
    return out.toString()
}

private fun closeTruncatedJson(repaired: String): String {
    val stack = ArrayDeque<Char>()
    var inString = false
    var escaped = false
    for (c in repaired) {
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                inString = false
            }
            continue
        }
        when (c) {
            '"' -> inString = true
            '{' -> stack.addLast('}')
            '[' -> stack.addLast(']')
            '}' -> if (stack.lastOrNull() == '}') stack.removeLast()
            ']' -> if (stack.lastOrNull() == ']') stack.removeLast()
        }
    }
    if (!inString && stack.isEmpty()) return repaired

    val sb = StringBuilder(repaired.trimEnd())
    if (inString) {
        if (escaped && sb.isNotEmpty() && sb[sb.length - 1] == '\\') {
            sb.setLength(sb.length - 1)
        }
        sb.append('"')
    }
    while (sb.isNotEmpty() && (sb[sb.length - 1] == ',' || sb[sb.length - 1].isWhitespace())) {
        sb.setLength(sb.length - 1)
    }
    while (stack.isNotEmpty()) {
        sb.append(stack.removeLast())
    }
    return sb.toString()
}

private fun salvageTruncatedDailyBriefJson(repaired: String): String? {
    val topicsKeyIdx =
        TOPICS_KEYS
            .mapNotNull { key -> repaired.indexOf("\"$key\"", ignoreCase = true).takeIf { it >= 0 } }
            .minOrNull()
            ?: return null
    val arrayStart = repaired.indexOf('[', startIndex = topicsKeyIdx)
    if (arrayStart < 0) return null

    var inString = false
    var escaped = false
    var topicDepth = 0
    var lastCompleteTopicEnd = -1
    for (i in (arrayStart + 1) until repaired.length) {
        val c = repaired[i]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (c == '\\') {
                escaped = true
            } else if (c == '"') {
                inString = false
            }
            continue
        }
        when (c) {
            '"' -> inString = true
            '{' -> topicDepth++
            '}' -> {
                if (topicDepth > 0) {
                    topicDepth--
                    if (topicDepth == 0) {
                        lastCompleteTopicEnd = i
                    }
                }
            }
            ']' -> if (topicDepth == 0) break
        }
    }
    if (lastCompleteTopicEnd < 0) return null
    val prefix = repaired.substring(0, lastCompleteTopicEnd + 1)
    return closeTruncatedJson(prefix)
}

private fun nextNonWhitespaceIndex(raw: String, startIndex: Int): Int {
    var idx = startIndex
    while (idx < raw.length && raw[idx].isWhitespace()) idx++
    return idx
}

private fun looksLikeNextObjectKey(raw: String, quoteStart: Int): Boolean {
    if (quoteStart >= raw.length || raw[quoteStart] != '"') return false
    var i = quoteStart + 1
    var len = 0
    while (i < raw.length && len < 64) {
        val ch = raw[i]
        if (ch == '\n' || ch == '\r') return false
        if (ch == '\\') {
            i += 2
            len += 2
            continue
        }
        if (ch == '"') {
            val colonIdx = nextNonWhitespaceIndex(raw, i + 1)
            return colonIdx < raw.length && raw[colonIdx] == ':'
        }
        i++
        len++
    }
    return false
}

private fun isHexDigit(c: Char): Boolean =
    c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

private fun JsonObject.getIgnoreCase(key: String): JsonElement? {
    get(key)?.let { return it }
    for (entryKey in keySet()) {
        if (entryKey.equals(key, ignoreCase = true)) {
            return get(entryKey)
        }
    }
    return null
}

private fun JsonObject.optFirstString(keys: List<String>): String? {
    for (key in keys) {
        val value = getIgnoreCase(key)?.extractCoercedString()
        if (!value.isNullOrEmpty()) return value
    }
    return null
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

private fun JsonObject.optFirstJsonArray(keys: List<String>): JsonArray? {
    for (key in keys) {
        val element = getIgnoreCase(key)
        if (element != null && element.isJsonArray) return element.asJsonArray
    }
    return null
}

private fun JsonObject.optFirstIntList(keys: List<String>): List<Int> {
    val element = keys.firstNotNullOfOrNull { getIgnoreCase(it) } ?: return emptyList()
    return when {
        element.isJsonNull -> emptyList()
        element.isJsonArray ->
            element.asJsonArray.flatMap { item -> extractIntsFromPrimitive(item) }
        element.isJsonPrimitive -> extractIntsFromPrimitive(element)
        else -> emptyList()
    }
}

private fun extractIntsFromPrimitive(item: JsonElement): List<Int> {
    if (!item.isJsonPrimitive) return emptyList()
    val primitive = item.asJsonPrimitive
    if (primitive.isNumber) {
        return listOfNotNull(runCatching { primitive.asInt }.getOrNull())
    }
    val text = runCatching { primitive.asString.trim() }.getOrNull().orEmpty()
    if (text.isEmpty()) return emptyList()
    return DIGITS_REGEX.findAll(text).mapNotNull { it.value.toIntOrNull() }.toList()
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
