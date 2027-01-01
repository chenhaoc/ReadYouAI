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

data class GlobalAiCitedArticle(
    val index: Int,
    val articleId: String,
    val title: String,
    val feedName: String,
    val valueScore: Int? = null,
)

data class GlobalAiMessage(
    val id: String,
    val isUser: Boolean,
    val content: String,
    val createdAtMillis: Long,
    val citedArticles: List<GlobalAiCitedArticle> = emptyList(),
)

data class GlobalAiSession(
    val id: String,
    val accountId: Int,
    val title: String,
    val scope: GlobalAiScope = GlobalAiScope.TODAY,
    val updatedAtMillis: Long,
    val messages: List<GlobalAiMessage> = emptyList(),
)

internal const val DEFAULT_GLOBAL_AI_MAX_ARTICLES = 80
internal val GLOBAL_AI_MAX_ARTICLES_OPTIONS = listOf(40, 80, 150, 250)
internal const val GLOBAL_AI_ARTICLE_LINK_PREFIX = "readyou-article://"
private const val GLOBAL_AI_MAX_CONTEXT_CHARS = 36_000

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
        "the", "and", "for", "with", "what", "which", "today", "recent", "best", "top", "articles",
        "summary", "summarize", "unread", "starred",
    )

internal fun extractSearchKeywordsFromQuestion(question: String): List<String> {
    val normalized = question.trim()
    if (normalized.isEmpty()) return emptyList()
    return questionSplitRegex
        .split(normalized)
        .map { it.trim() }
        .filter { token ->
            token.length >= 2 && token.lowercase(Locale.ROOT) !in stopWords
        }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .take(4)
}

internal fun extractCitedArticleIndices(replyText: String, maxIndex: Int): List<Int> {
    if (replyText.isBlank() || maxIndex <= 0) return emptyList()
    val result = LinkedHashSet<Int>()
    citationBracketRegex.findAll(replyText).forEach { match ->
        val idx = match.groupValues[1].toIntOrNull()
        if (idx != null && idx in 1..maxIndex) {
            result.add(idx)
        }
    }
    return result.toList()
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
    Regex("""(?:\*\*)?《([^》\n]{1,120})》(?:\*\*)?\s*\[(\d{1,3})](?!\()""")
private val boldTitleWithCitationRegex =
    Regex("""\*\*([^*\n]{2,120})\*\*\s*\[(\d{1,3})](?!\()""")

internal fun formatGlobalAiMessageMarkdown(
    content: String,
    citedArticles: List<GlobalAiCitedArticle>,
): String {
    if (citedArticles.isEmpty()) return content
    val byIndex = citedArticles.associateBy { it.index }

    fun safeLinkLabel(raw: String): String =
        raw.replace("[", "【").replace("]", "】").trim()

    // 1. Convert 《Title》[N] or **《Title》** [N] directly into clickable [Title](url)
    var formatted =
        bookTitleWithCitationRegex.replace(content) { match ->
            val titleText = match.groupValues[1].trim()
            val idx = match.groupValues[2].toIntOrNull()
            val cited = idx?.let(byIndex::get)
            if (cited != null) {
                "[${safeLinkLabel(titleText)}](${encodeGlobalAiArticleLink(cited.articleId)})"
            } else {
                match.value
            }
        }

    // 2. Convert **Title** [N] into clickable [Title](url)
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

    // 3. Convert plain exact article title followed by [N] into clickable [Title](url)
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

    // 4. Keep any remaining standalone [N] compact instead of expanding long titles mid-sentence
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

    return formatted.trim()
}

internal fun buildGlobalAiAssistantPrompt(valueScoreCriteria: String): String =
    buildString {
        appendLine("你是 ReadYouAI 的全局阅读助手，负责基于用户本地 RSS 文章库回答问题、筛选高价值文章并梳理核心信息。")
        appendLine()
        appendLine("严格要求：")
        appendLine("1. 优先依据提供的编号文章列表（[1]..[N]）作答，绝对不要编造列表中不存在的本地文章。")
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
    val contextBuilder =
        StringBuilder().apply {
            appendLine("检索范围：$scopeLabel（共提供 ${boundedArticles.size} 篇候选文章）")
            appendLine()
        }

    boundedArticles.forEachIndexed { idx, item ->
        val number = idx + 1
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

        if (contextBuilder.length + block.length <= GLOBAL_AI_MAX_CONTEXT_CHARS) {
            contextBuilder.append(block)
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
    }

    return contextBuilder.toString().trim() to citedList
}
