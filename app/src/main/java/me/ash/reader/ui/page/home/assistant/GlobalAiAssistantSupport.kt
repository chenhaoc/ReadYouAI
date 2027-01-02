package me.ash.reader.ui.page.home.assistant

import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.ui.page.home.reading.extractAiSummaryPlainText
import me.ash.reader.ui.page.home.reading.resolveAiValueScoreCriteria

enum class GlobalAiScope {
    TODAY,
    LAST_7_DAYS,
    UNREAD,
    STARRED,
    HIGH_VALUE,
}

data class GlobalAiQuickPrompt(
    val id: String,
    val prompt: String,
    val scope: GlobalAiScope? = null,
)

data class GlobalAiCitedArticle(
    val index: Int,
    val articleId: String,
    val title: String,
    val feedName: String,
    val valueScore: Int? = null,
)

data class GlobalAiRetrievalMeta(
    val retrievedCount: Int = 0,
    val dateRangeLabel: String = "",
    val scopeLabel: String = "",
    val autoExpanded: Boolean = false,
    val deepReadCount: Int = 0,
    val candidates: List<GlobalAiCitedArticle> = emptyList(),
)

data class GlobalAiMessage(
    val id: String,
    val isUser: Boolean,
    val content: String,
    val createdAtMillis: Long,
    val citedArticles: List<GlobalAiCitedArticle> = emptyList(),
    val retrievalMeta: GlobalAiRetrievalMeta? = null,
)

data class GlobalAiSession(
    val id: String,
    val accountId: Int,
    val title: String,
    val scope: GlobalAiScope = GlobalAiScope.TODAY,
    val groupId: String? = null,
    val updatedAtMillis: Long,
    val messages: List<GlobalAiMessage> = emptyList(),
)

enum class GlobalAiTtsEnqueueMode {
    SUMMARY,
    FULL_TEXT,
}

internal const val DEFAULT_GLOBAL_AI_MAX_ARTICLES = 80
internal val GLOBAL_AI_MAX_ARTICLES_OPTIONS = listOf(40, 80, 150, 250)
internal const val GLOBAL_AI_ARTICLE_LINK_PREFIX = "readyou-article://"
internal const val GLOBAL_AI_MAX_CONTEXT_CHARS = 36_000
private const val GLOBAL_AI_MAX_DEEP_READ_ARTICLES = 3
private const val GLOBAL_AI_MAX_DEEP_READ_CHARS_PER_ARTICLE = 4_000

internal fun normalizeGlobalAiMaxArticles(raw: Int): Int =
    GLOBAL_AI_MAX_ARTICLES_OPTIONS.firstOrNull { it == raw } ?: DEFAULT_GLOBAL_AI_MAX_ARTICLES

internal fun resolveSnippetCharsForArticleCount(count: Int): Int =
    when {
        count <= 40 -> 320
        count <= 100 -> 200
        count <= 180 -> 130
        else -> 90
    }

private val citationBracketRegex = Regex("""\[(\d{1,3})]""")
private val questionSplitRegex = Regex("""[\s,，。？！?!、；;：:（）()《》“”"'【】\[\]/\\|+]+""")

private val stopWords =
    setOf(
        "今天", "今日", "昨天", "最近", "近期", "本周", "这周", "过去", "几天", "一周", "一个月",
        "最有", "价值", "值得", "推荐", "文章", "新闻", "资讯", "内容", "消息", "动态", "进展",
        "哪些", "什么", "怎么", "如何", "为什么", "有没有", "帮我", "请问", "一下", "总结", "概括",
        "梳理", "整理", "分析", "对比", "列出", "挑出", "看看", "未读", "星标", "收藏", "高分",
        "长文", "深度", "关注", "领域", "核心", "观点", "我的", "这里", "里面", "关于", "有关",
        "详细", "细节", "展开", "讲讲", "说说", "具体", "前面", "上面", "刚才", "这篇", "那篇",
        "the", "and", "for", "with", "what", "which", "today", "recent", "best", "top", "articles",
        "summary", "summarize", "unread", "starred",
    )

private val chineseQueryDelimiterRegex =
    Regex(
        "(?:今天|今日|昨天|最近|近期|本周|这周|过去|几天|一周|一个月|请问|帮我|告诉我|想知道|查一下|找一下|" +
            "有没有|有什么|有哪些|哪些|什么|怎么|如何|为什么|关于|有关|以及|还有|或者|并且|值得看|值得读|最有价值|" +
            "总结一下|概括一下|梳理一下|整理一下|分析一下|对比一下|展开讲讲|详细讲讲|说说|讲讲|看看|" +
            "新闻|资讯|文章|消息|动态|进展|内容|报道|讨论|趋势|亮点|要点|汇总|总结|梳理|分析|的|和|与|跟|在|中|里|吗|呢|啊|吧)"
    )

internal fun extractSearchKeywordsFromQuestion(question: String): List<String> {
    val normalized = question.trim()
    if (normalized.isEmpty()) return emptyList()
    val rawTokens =
        questionSplitRegex
            .split(normalized)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    val expanded = mutableListOf<String>()
    for (token in rawTokens) {
        val lower = token.lowercase(Locale.ROOT)
        if (lower in stopWords) continue
        val hasCjk = token.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
        if (hasCjk && token.length >= 6) {
            val subTokens =
                chineseQueryDelimiterRegex
                    .split(token)
                    .map { it.trim() }
                    .filter { sub ->
                        sub.length >= 2 && sub.lowercase(Locale.ROOT) !in stopWords
                    }
            if (subTokens.isNotEmpty()) {
                expanded.addAll(subTokens)
            } else if (token.length >= 2) {
                expanded.add(token)
            }
        } else if (token.length >= 2) {
            expanded.add(token)
        }
    }
    return expanded
        .distinctBy { it.lowercase(Locale.ROOT) }
        .take(4)
}

internal fun extractCitedArticleIndices(replyText: String, maxIndex: Int): List<Int> {
    if (replyText.isBlank() || maxIndex <= 0) return emptyList()
    return extractCitedArticleIndices(replyText, (1..maxIndex).toSet())
}

internal fun extractCitedArticleIndices(replyText: String, validIndices: Set<Int>): List<Int> {
    if (replyText.isBlank() || validIndices.isEmpty()) return emptyList()
    val result = LinkedHashSet<Int>()
    citationBracketRegex.findAll(replyText).forEach { match ->
        val idx = match.groupValues[1].toIntOrNull()
        if (idx != null && idx in validIndices) {
            result.add(idx)
        }
    }
    return result.toList()
}

private val ordinalNumberRegex = Regex("""第\s*([1-9]\d?|[一二三四五六七八九十两])\s*(?:篇文章|条新闻|篇|条|个)""")
private val firstNRegex = Regex("""前\s*([2-3]|[两二三])\s*(?:篇|条|个)""")

internal fun matchFollowUpArticlesForDeepRead(
    question: String,
    previousCitations: List<GlobalAiCitedArticle>,
    maxCount: Int = GLOBAL_AI_MAX_DEEP_READ_ARTICLES,
): List<GlobalAiCitedArticle> {
    if (question.isBlank() || previousCitations.isEmpty()) return emptyList()
    val matched = LinkedHashMap<String, GlobalAiCitedArticle>()

    // 1. Match "前两篇 / 前3篇"
    firstNRegex.find(question)?.let { match ->
        val n = parseChineseOrArabicNumber(match.groupValues[1]) ?: 0
        previousCitations.take(n.coerceIn(0, maxCount)).forEach { item ->
            matched.putIfAbsent(item.articleId, item)
        }
    }

    // 2. Match explicit ordinals like "第1篇 / 第二篇 / 第 1 和第 2 篇"
    ordinalNumberRegex.findAll(question).forEach { match ->
        val ordinal = parseChineseOrArabicNumber(match.groupValues[1]) ?: return@forEach
        val target = previousCitations.getOrNull(ordinal - 1) ?: return@forEach
        if (matched.size < maxCount) {
            matched.putIfAbsent(target.articleId, target)
        }
    }

    // 3. Match title fragments mentioned in the follow-up question
    val lowerQuestion = question.lowercase(Locale.ROOT)
    for (cited in previousCitations) {
        if (matched.size >= maxCount) break
        val normalizedTitle = cited.title.trim().lowercase(Locale.ROOT)
        val prefixHit =
            normalizedTitle.length >= 4 &&
                lowerQuestion.contains(normalizedTitle.take(minOf(6, normalizedTitle.length)))
        val tokenHit =
            questionSplitRegex
                .split(normalizedTitle)
                .any { token ->
                    if (token.length < 4 || token in stopWords || token.all(Char::isDigit)) {
                        false
                    } else if (lowerQuestion.contains(token)) {
                        true
                    } else if (token.length >= 6) {
                        val prefix = token.take(4)
                        prefix !in stopWords && !prefix.all(Char::isDigit) && lowerQuestion.contains(prefix)
                    } else {
                        false
                    }
                }
        if (prefixHit || tokenHit) {
            matched.putIfAbsent(cited.articleId, cited)
        }
    }

    // 4. Generic single-article follow-up ("这篇 / 刚才那篇 / 展开讲讲") when only 1 article was cited
    if (
        matched.isEmpty() &&
            previousCitations.size == 1 &&
            (question.contains("这篇") || question.contains("那篇") || question.contains("展开") || question.contains("细节"))
    ) {
        val single = previousCitations.first()
        matched[single.articleId] = single
    }

    return matched.values.take(maxCount)
}

private fun parseChineseOrArabicNumber(token: String): Int? =
    when (token.trim()) {
        "一" -> 1
        "二", "两" -> 2
        "三" -> 3
        "四" -> 4
        "五" -> 5
        "六" -> 6
        "七" -> 7
        "八" -> 8
        "九" -> 9
        "十" -> 10
        else -> token.trim().toIntOrNull()
    }

internal fun buildDeepReadFullTextSnippet(
    articles: List<Pair<GlobalAiCitedArticle, String>>,
): String? {
    if (articles.isEmpty()) return null
    return buildString {
        appendLine("以下是用户追问涉及的关联文章完整正文节选，请基于这些原文细节准确作答：")
        appendLine()
        articles.forEach { (cited, rawFullText) ->
            val plain = extractAiSummaryPlainText(rawFullText).ifBlank { rawFullText.trim() }
            if (plain.isNotBlank()) {
                appendLine("### [${cited.index}] 《${cited.title}》（来源：${cited.feedName}）")
                appendLine(plain.take(GLOBAL_AI_MAX_DEEP_READ_CHARS_PER_ARTICLE))
                appendLine()
            }
        }
    }.trim().takeIf { it.isNotBlank() }
}

internal fun encodeGlobalAiArticleLink(articleId: String): String =
    GLOBAL_AI_ARTICLE_LINK_PREFIX + URLEncoder.encode(articleId, Charsets.UTF_8.name())

internal fun decodeGlobalAiArticleLink(url: String): String? {
    if (!url.startsWith(GLOBAL_AI_ARTICLE_LINK_PREFIX)) return null
    val encoded = url.removePrefix(GLOBAL_AI_ARTICLE_LINK_PREFIX)
    if (encoded.isBlank()) return null
    return runCatching { URLDecoder.decode(encoded, Charsets.UTF_8.name()) }.getOrNull()
}

private val standaloneCitationRegex = Regex("""\[(\d{1,3})](?!\()""")
private val bookTitleWithCitationRegex =
    Regex("""(\*\*)?《([^》\n]{1,120})》(\*\*)?\s*\[(\d{1,3})](?!\()(\*\*)?""")
private val boldTitleWithCitationRegex =
    Regex("""\*\*([^*\n]{2,120})\*\*\s*\[(\d{1,3})](?!\()""")
private val markdownCodeSegmentRegex = Regex("""(```[\s\S]*?```|`[^`\n]+`)""")
private val internalArticleMarkdownLinkRegex =
    Regex("""\[([^\]]+)]\(${Regex.escape(GLOBAL_AI_ARTICLE_LINK_PREFIX)}[^)]+\)""")

internal fun stripGlobalAiInternalLinksForCopy(text: String): String =
    internalArticleMarkdownLinkRegex.replace(text) { match -> match.groupValues[1] }

internal fun formatGlobalAiMessageMarkdown(
    content: String,
    citedArticles: List<GlobalAiCitedArticle>,
): String {
    if (citedArticles.isEmpty()) return content
    val byIndex = citedArticles.associateBy { it.index }

    fun safeLinkLabel(raw: String): String =
        raw.replace("[", "【").replace("]", "】").trim()

    fun transformPlainSegment(segment: String): String {
        var formatted =
            bookTitleWithCitationRegex.replace(segment) { match ->
                val openBold = match.groupValues[1]
                val titleText = match.groupValues[2].trim()
                val innerCloseBold = match.groupValues[3]
                val idx = match.groupValues[4].toIntOrNull()
                val outerCloseBold = match.groupValues[5]
                val cited = idx?.let(byIndex::get)
                if (cited != null) {
                    val link = "[${safeLinkLabel(titleText)}](${encodeGlobalAiArticleLink(cited.articleId)})"
                    if (openBold.isNotEmpty() && (innerCloseBold.isNotEmpty() || outerCloseBold.isNotEmpty())) {
                        "**$link**"
                    } else if (openBold.isNotEmpty()) {
                        "$openBold$link"
                    } else {
                        "$link$outerCloseBold"
                    }
                } else {
                    match.value
                }
            }

        formatted =
            boldTitleWithCitationRegex.replace(formatted) { match ->
                val titleText = match.groupValues[1].trim()
                val idx = match.groupValues[2].toIntOrNull()
                val cited = idx?.let(byIndex::get)
                if (cited != null) {
                    "[${safeLinkLabel(titleText)}](${encodeGlobalAiArticleLink(cited.articleId)})"
                } else {
                    match.value
                }
            }

        citedArticles.forEach { cited ->
            val rawTitle = cited.title.trim()
            if (rawTitle.isNotEmpty()) {
                val escaped = Regex.escape(rawTitle)
                val titleRegex = Regex("""$escaped\s*\[${cited.index}](?!\()""")
                formatted =
                    titleRegex.replace(formatted) {
                        "[${safeLinkLabel(rawTitle)}](${encodeGlobalAiArticleLink(cited.articleId)})"
                    }
            }
        }

        formatted =
            standaloneCitationRegex.replace(formatted) { match ->
                val idx = match.groupValues[1].toIntOrNull()
                val cited = idx?.let(byIndex::get)
                if (cited != null) {
                    "[〔$idx〕](${encodeGlobalAiArticleLink(cited.articleId)})"
                } else {
                    match.value
                }
            }
        return formatted
    }

    val out = StringBuilder(content.length + 64)
    var cursor = 0
    for (codeMatch in markdownCodeSegmentRegex.findAll(content)) {
        if (codeMatch.range.first > cursor) {
            out.append(transformPlainSegment(content.substring(cursor, codeMatch.range.first)))
        }
        out.append(codeMatch.value)
        cursor = codeMatch.range.last + 1
    }
    if (cursor < content.length) {
        out.append(transformPlainSegment(content.substring(cursor)))
    }
    return out.toString().trim()
}

internal fun buildGlobalAiAssistantPrompt(valueScoreCriteria: String): String =
    buildString {
        appendLine("你是 ReadYouAI 的全局阅读助手，负责基于用户本地 RSS 文章库回答问题、筛选高价值文章并梳理核心信息。")
        appendLine()
        appendLine("严格要求：")
        appendLine("1. 优先依据提供的编号文章列表（[1]..[N]）以及补充的原文全文作答，绝对不要编造列表中不存在的本地文章。")
        appendLine("2. 重点推荐文章（建议 3~6 篇）请用清晰的分节条目：`### 1. 《文章标题》 [1]`，紧跟 1~2 句精炼说明来源与核心看点（系统会自动将《文章标题》转为可点击链接）。")
        appendLine("3. 不要在文末重复列出参考文献或引用列表；在「说明与建议」里概括被跳过的同类快讯（如车企销量快报、常规公告）时，只概括类别和大致数量，不要罗列编号。如确实需要列举多篇文章，必须使用无序列表（`- 《文章标题》 [N]`）每篇单独占一行，严禁在一句话中串写多个编号。")
        appendLine("4. 如果列表中没有直接相关的文章，请明确说明本地当前范围下未检索到相关内容，再给出建议（如切换时间范围或开启联网搜索）。")
        appendLine("5. 回答使用清爽的 Markdown 排版（优先用 `##`/`###` 分节、列表、**加粗**关键词，尽量不要用 `#` 一级大标题），使用简体中文。")
        appendLine()
        appendLine("用户的关注主题与价值判断偏好：")
        appendLine(resolveAiValueScoreCriteria(valueScoreCriteria))
    }.trim()

internal fun selectBalancedCandidatesAcrossDays(
    articles: List<ArticleWithFeed>,
    maxCount: Int = DEFAULT_GLOBAL_AI_MAX_ARTICLES,
): List<ArticleWithFeed> {
    if (articles.size <= maxCount) return articles
    val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val byDay =
        articles
            .groupBy { dayFormat.format(it.article.date) }
            .entries
            .sortedByDescending { it.key }
            .map { (_, dayItems) ->
                dayItems
                    .sortedWith(
                        compareByDescending<ArticleWithFeed> { it.article.aiValueScore ?: 0 }
                            .thenByDescending { if (it.article.isStarred) 1 else 0 }
                            .thenByDescending { if (!it.article.highlightLabel.isNullOrBlank()) 1 else 0 }
                            .thenByDescending { if (!it.article.aiSummary.isNullOrBlank()) 1 else 0 }
                            .thenByDescending { it.article.date.time }
                    )
                    .toMutableList()
            }

    val selected = ArrayList<ArticleWithFeed>(maxCount)
    var round = 0
    while (selected.size < maxCount) {
        var addedInRound = false
        for (bucket in byDay) {
            if (round < bucket.size && selected.size < maxCount) {
                selected.add(bucket[round])
                addedInRound = true
            }
        }
        if (!addedInRound) break
        round++
    }
    return selected
}

internal fun computeArticleDateRangeLabel(articles: List<ArticleWithFeed>): String {
    if (articles.isEmpty()) return ""
    val fmt = SimpleDateFormat("MM-dd", Locale.US)
    val minTime = articles.minOf { it.article.date.time }
    val maxTime = articles.maxOf { it.article.date.time }
    val start = fmt.format(Date(minTime))
    val end = fmt.format(Date(maxTime))
    return if (start == end) start else "$start ~ $end"
}

internal fun buildGlobalAiArticleContext(
    scopeLabel: String,
    articles: List<ArticleWithFeed>,
    maxArticles: Int = DEFAULT_GLOBAL_AI_MAX_ARTICLES,
): Pair<String, List<GlobalAiCitedArticle>> {
    if (articles.isEmpty()) {
        return "当前范围（$scopeLabel）内没有匹配的文章。" to emptyList()
    }
    val boundedArticles = articles.take(maxArticles.coerceAtLeast(1))
    val maxSnippetChars = resolveSnippetCharsForArticleCount(boundedArticles.size)
    val dateFormat = SimpleDateFormat("MM-dd HH:mm", Locale.US)
    val citedList = mutableListOf<GlobalAiCitedArticle>()
    val bodyBuilder = StringBuilder()
    val reservedHeaderChars = scopeLabel.length + 48

    for (item in boundedArticles) {
        val number = citedList.size + 1
        val article = item.article
        val feedName = item.feed.name
        val scoreText = article.aiValueScore?.let { " | 价值分:${it}/5" }.orEmpty()
        val statusFlags =
            buildList {
                if (article.isUnread) add("未读")
                if (article.isStarred) add("星标")
                if (!article.highlightLabel.isNullOrBlank()) add("标签:${article.highlightLabel}")
            }.joinToString(",").takeIf { it.isNotEmpty() }?.let { " | $it" }.orEmpty()

        val summaryOrDesc =
            article.aiSummary
                ?.takeIf { it.isNotBlank() }
                ?.trim()
                ?: extractAiSummaryPlainText(article.shortDescription.ifBlank { article.rawDescription })
        val snippet = summaryOrDesc.replace(Regex("\\s+"), " ").take(maxSnippetChars)

        val block =
            buildString {
                appendLine("[$number] 《${article.title.trim()}》")
                appendLine("来源：$feedName | 时间：${dateFormat.format(Date(article.date.time))}$scoreText$statusFlags")
                if (!article.aiValueReason.isNullOrBlank()) {
                    appendLine("价值理由：${article.aiValueReason}")
                }
                if (snippet.isNotBlank()) {
                    appendLine("摘要：$snippet")
                }
                appendLine()
            }

        if (reservedHeaderChars + bodyBuilder.length + block.length > GLOBAL_AI_MAX_CONTEXT_CHARS) {
            break
        }
        bodyBuilder.append(block)
        citedList.add(
            GlobalAiCitedArticle(
                index = number,
                articleId = article.id,
                title = article.title,
                feedName = feedName,
                valueScore = article.aiValueScore,
            )
        )
    }

    val context =
        buildString {
            appendLine("检索范围：$scopeLabel（共提供 ${citedList.size} 篇候选文章）")
            appendLine()
            append(bodyBuilder)
        }.trim()
    return context to citedList
}

internal fun buildGlobalAiConversationExportMarkdown(
    session: GlobalAiSession,
    scopeLabel: String,
): String {
    val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    return buildString {
        appendLine("# ${session.title}")
        appendLine()
        appendLine("- 来源：ReadYouAI 全局 AI 助手")
        appendLine("- 检索范围：$scopeLabel")
        appendLine("- 导出时间：${dateFormat.format(Date())}")
        appendLine()
        session.messages.forEach { msg ->
            if (msg.isUser) {
                appendLine("## 提问")
                appendLine()
                appendLine(msg.content.trim())
                appendLine()
            } else {
                appendLine("## 回答")
                appendLine()
                appendLine(msg.content.trim())
                if (msg.citedArticles.isNotEmpty()) {
                    appendLine()
                    appendLine("### 引用文章")
                    msg.citedArticles.forEach { cited ->
                        val scoreSuffix = cited.valueScore?.let { "（${it}分）" }.orEmpty()
                        appendLine("- [${cited.index}] 《${cited.title}》 · ${cited.feedName}$scoreSuffix")
                    }
                }
                appendLine()
            }
        }
    }.trim()
}
