package me.ash.reader.ui.page.home.flow

import java.net.URI
import kotlin.math.abs
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed

private const val MAX_ACTIVE_CLUSTERS_PER_BUCKET = 120
private const val MAX_CLUSTER_TIME_DIFF_MS = 24L * 60L * 60L * 1000L
private const val MAX_SUMMARY_CHARS = 180

private val TRACKING_QUERY_PARAMS =
    setOf("ref", "source", "spm", "from", "share", "fbclid", "gclid", "s")

private val LEADING_NOISE_TAG_REGEX =
    Regex("""^\s*(?:[【\[](?:快讯|突发|独家|视频|图集|直播|转载|观点|专栏|深度|breaking|update|exclusive|video|watch)[】\]]\s*|(?:快讯|突发|独家|breaking|update|exclusive)\s*[：:|｜]\s*)+""", RegexOption.IGNORE_CASE)

private val BRACKETED_MEDIA_TAG_REGEX =
    Regex("""[【\[](?:视频|组图|多图|直播|广告|推广|转载|附链接|video|audio|podcast)[】\]]""", RegexOption.IGNORE_CASE)

private val TRAILING_SOURCE_TAG_REGEX =
    Regex("""\s*(?:-|—|–|\||｜)\s*[\u4e00-\u9fffA-Za-z0-9·]{2,12}\s*$""")

private val HTML_TAG_REGEX = Regex("""<[^>]*>""")
private val LATIN_TOKEN_REGEX = Regex("""[a-z0-9]+(?:[._-][a-z0-9]+)*""")
private val CJK_RUN_REGEX = Regex("""[\u4e00-\u9fff]+""")
private val DIGIT_REGEX = Regex("""\d""")
private val LETTER_REGEX = Regex("""[a-z]""")
private val PURE_NUMBER_REGEX = Regex("""^\d+(?:[._-]\d+)*$""")

private val ATTACHED_SERIES_VERSION_REGEX =
    Regex("""(?<![a-z0-9])([a-z]{1,10})[-_.]?(\d+(?:\.\d+)*[a-z]?)(?![a-z0-9])""")

private val SPACED_SERIES_VERSION_REGEX =
    Regex(
        """([a-z]{2,14}|[\u4e00-\u9fff]{2,4})\s*(\d{1,3}(?:\.\d+)?)(?![\d.]|\s*(?:元|万|亿|美元|美金|港币|欧元|日元|%|折|月|日|号|年|小时|分钟|秒|天|周|岁|人|台|辆|部|家|款|nm|gb|tb|mb|kb|w|hz|khz|mhz|ghz|mah|mp|mm|cm|kg|km|fps|k\b))"""
    )

private val IGNORED_VERSION_TOKENS =
    setOf("mp3", "mp4", "h264", "h265", "utf8", "b2b", "b2c", "c2c", "k8s", "p2p", "w3c")

private val NON_PRODUCT_CJK_PREFIX_ENDINGS =
    setOf('约', '近', '超', '破', '达', '共', '仅', '满', '至', '从', '将', '已', '为', '有', '含', '比', '较', '增', '涨', '跌', '降', '高', '低', '前', '后', '新', '到', '在', '于', '和', '与', '或', '按', '每', '满', '售', '价', '升', '降', '快', '慢', '多', '少', '长', '短', '重', '轻', '厚', '薄', '大', '小', '充', '补', '跑', '航', '看', '用', '测', '买', '卖', '赚', '亏', '花', '省', '送', '扣', '减', '加', '乘', '除', '第', '倍', '期', '轮', '条', '篇', '项', '位', '名', '组', '批', '次', '年', '月', '日')

private val NON_PRODUCT_CJK_PREFIXES =
    setOf("售价", "价格", "起售", "报价", "发布", "超过", "达到", "突破", "增长", "下降", "上涨", "下跌", "提升", "高达", "低于", "高于", "共计", "约有", "已有", "仅有", "满额", "充电", "续航", "补能", "快充", "融资", "估值", "市值", "销量", "利润", "营收", "同比", "环比")

private val GENERIC_LATIN_TOKENS =
    setOf(
        "ai",
        "app",
        "api",
        "ios",
        "mac",
        "pc",
        "os",
        "tv",
        "vr",
        "ar",
        "xr",
        "ev",
        "5g",
        "6g",
        "pro",
        "max",
        "plus",
        "mini",
        "air",
        "ultra",
        "lite",
        "beta",
        "open",
        "tech",
        "news",
        "data",
        "code",
        "web",
        "net",
        "usb",
        "gpu",
        "cpu",
        "npu",
        "llm",
        "agi",
        "ceo",
        "cfo",
        "ipo",
    )

private val DIGEST_BOILERPLATE_KEYWORDS =
    listOf(
        "早报",
        "晚报",
        "日报",
        "周报",
        "月报",
        "精选",
        "汇总",
        "合集",
        "一览",
        "daily digest",
        "weekly roundup",
        "newsletter",
    )

private val LATIN_STOPWORDS =
    setOf(
        "the",
        "and",
        "for",
        "with",
        "that",
        "this",
        "from",
        "into",
        "over",
        "after",
        "before",
        "about",
        "what",
        "when",
        "where",
        "which",
        "will",
        "have",
        "has",
        "had",
        "are",
        "was",
        "were",
        "been",
        "being",
        "not",
        "but",
        "can",
        "may",
        "its",
        "our",
        "your",
        "their",
        "more",
        "most",
        "new",
        "now",
        "how",
        "why",
        "who",
        "all",
        "out",
        "off",
        "than",
        "just",
        "says",
        "said",
        "via",
        "here",
        "first",
        "report",
        "reports",
        "reported",
    )

private val CJK_STOP_BIGRAMS =
    setOf(
        "消息",
        "报道",
        "获悉",
        "据悉",
        "日前",
        "近日",
        "今日",
        "今天",
        "昨天",
        "昨日",
        "网友",
        "热议",
        "快讯",
        "独家",
        "重磅",
        "突发",
        "正式",
        "宣布",
        "发布",
        "推出",
        "曝光",
        "表示",
        "回应",
        "预计",
        "即将",
        "已经",
        "开始",
        "最新",
        "官方",
        "全新",
        "迎来",
    )

data class FlowClusterMember(
    val articleWithFeed: ArticleWithFeed,
    val pagingIndex: Int,
)

data class FlowTopicClusterPlan(
    val foldedByPrimaryId: Map<String, List<FlowClusterMember>> = emptyMap(),
    val hiddenDuplicateIds: Set<String> = emptySet(),
) {
    fun foldedMembers(primaryId: String): List<FlowClusterMember> =
        foldedByPrimaryId[primaryId].orEmpty()

    companion object {
        val Empty = FlowTopicClusterPlan()
    }
}

private data class TitleSignature(
    val isDigestBoilerplate: Boolean,
    val latinTokens: Set<String>,
    val anchorLatinTokens: Set<String>,
    val cjkBigrams: Set<String>,
    val seriesVersions: Map<String, Set<String>>,
) {
    val combinedSize: Int = latinTokens.size + cjkBigrams.size
}

private data class SummarySignature(
    val latinTokens: Set<String>,
    val anchorLatinTokens: Set<String>,
    val cjkBigrams: Set<String>,
) {
    val combinedSize: Int = latinTokens.size + cjkBigrams.size

    companion object {
        val Empty = SummarySignature(emptySet(), emptySet(), emptySet())
    }
}

private class ActiveCluster(
    val primaryId: String,
    val primaryTimeMillis: Long,
    val canonicalUrl: String?,
    val signature: TitleSignature,
    val summary: SummarySignature,
    val feedIds: MutableSet<String>,
    val members: MutableList<FlowClusterMember>,
)

fun buildFlowTopicClusterPlan(
    items: List<ArticleFlowItem>,
    titleNormalizer: (String) -> String = { it },
): FlowTopicClusterPlan {
    if (items.size < 2) return FlowTopicClusterPlan.Empty

    val foldedByPrimaryId = LinkedHashMap<String, List<FlowClusterMember>>()
    val hiddenDuplicateIds = HashSet<String>()
    val activeClusters = ArrayDeque<ActiveCluster>()

    items.forEachIndexed { pagingIndex, flowItem ->
        when (flowItem) {
            is ArticleFlowItem.Date -> {
                activeClusters.clear()
            }
            is ArticleFlowItem.Article -> {
                val awf = flowItem.articleWithFeed
                val article = awf.article
                val feed = awf.feed
                val preview =
                    if (feed.isTranslationEnabled) {
                        resolveTranslatedListPreview(
                            translationBlocks = article.translationBlocksZh,
                            fallbackTitle = article.title,
                            fallbackDescription = article.shortDescription,
                        )
                    } else {
                        ArticleListTranslationPreview(
                            title = article.title,
                            shortDescription = article.shortDescription,
                        )
                    }
                val canonicalUrl = canonicalizeArticleUrl(article.link)
                val signature = extractTitleSignature(titleNormalizer(preview.title))
                val summary =
                    if (signature.isDigestBoilerplate) {
                        SummarySignature.Empty
                    } else {
                        val rawSummary =
                            article.aiSummary?.takeIf { it.isNotBlank() }
                                ?: preview.shortDescription
                        extractSummarySignature(rawSummary, titleNormalizer)
                    }
                val articleTime = article.date.time

                var matchedCluster: ActiveCluster? = null
                for (cluster in activeClusters.asReversed()) {
                    if (feed.id in cluster.feedIds) continue
                    if (abs(articleTime - cluster.primaryTimeMillis) > MAX_CLUSTER_TIME_DIFF_MS) {
                        continue
                    }
                    if (isClusterMatch(cluster, canonicalUrl, signature, summary)) {
                        matchedCluster = cluster
                        break
                    }
                }

                if (matchedCluster != null) {
                    matchedCluster.feedIds += feed.id
                    matchedCluster.members += FlowClusterMember(awf, pagingIndex)
                    foldedByPrimaryId[matchedCluster.primaryId] = matchedCluster.members.toList()
                    hiddenDuplicateIds += article.id
                } else {
                    if (activeClusters.size >= MAX_ACTIVE_CLUSTERS_PER_BUCKET) {
                        activeClusters.removeFirst()
                    }
                    activeClusters.addLast(
                        ActiveCluster(
                            primaryId = article.id,
                            primaryTimeMillis = articleTime,
                            canonicalUrl = canonicalUrl,
                            signature = signature,
                            summary = summary,
                            feedIds = hashSetOf(feed.id),
                            members = mutableListOf(),
                        )
                    )
                }
            }
        }
    }

    if (hiddenDuplicateIds.isEmpty()) return FlowTopicClusterPlan.Empty
    return FlowTopicClusterPlan(
        foldedByPrimaryId = foldedByPrimaryId,
        hiddenDuplicateIds = hiddenDuplicateIds,
    )
}

internal fun canonicalizeArticleUrl(rawUrl: String?): String? {
    val trimmed = rawUrl?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val rawHost = uri.host?.lowercase()?.trim() ?: return null
    val host =
        when {
            rawHost.startsWith("www.") -> rawHost.removePrefix("www.")
            rawHost.startsWith("mobile.") -> rawHost.removePrefix("mobile.")
            rawHost.startsWith("m.") -> rawHost.removePrefix("m.")
            else -> rawHost
        }
    if (host.isEmpty()) return null
    val path = uri.rawPath.orEmpty().trimEnd('/')
    if (path.isEmpty()) return null

    val filteredQuery =
        uri.rawQuery
            ?.split('&')
            ?.mapNotNull { part ->
                if (part.isBlank()) return@mapNotNull null
                val eqIndex = part.indexOf('=')
                val key = (if (eqIndex >= 0) part.substring(0, eqIndex) else part).lowercase()
                if (key.startsWith("utm_") || key in TRACKING_QUERY_PARAMS) {
                    null
                } else {
                    part
                }
            }
            ?.sorted()
            ?.joinToString("&")
            .orEmpty()

    return if (filteredQuery.isEmpty()) {
        "$host$path"
    } else {
        "$host$path?$filteredQuery"
    }
}

private fun isClusterMatch(
    cluster: ActiveCluster,
    candidateUrl: String?,
    candidateSig: TitleSignature,
    candidateSummary: SummarySignature,
): Boolean {
    // Channel 1: Exact canonical URL match across feeds
    if (candidateUrl != null && cluster.canonicalUrl != null && candidateUrl == cluster.canonicalUrl) {
        return true
    }
    return areSignaturesSimilar(
        a = cluster.signature,
        b = candidateSig,
        summaryA = cluster.summary,
        summaryB = candidateSummary,
    )
}

private fun areSignaturesSimilar(
    a: TitleSignature,
    b: TitleSignature,
    summaryA: SummarySignature,
    summaryB: SummarySignature,
): Boolean {
    if (a.isDigestBoilerplate || b.isDigestBoilerplate) return false
    if (hasSeriesVersionConflict(a, b)) return false

    val validA = a.combinedSize >= 3 || a.anchorLatinTokens.size >= 2
    val validB = b.combinedSize >= 3 || b.anchorLatinTokens.size >= 2
    if (!validA || !validB) return false

    val sharedLatin = a.latinTokens.count { it in b.latinTokens }
    val sharedCjk = a.cjkBigrams.count { it in b.cjkBigrams }
    val sharedAnchors = a.anchorLatinTokens.filter { it in b.anchorLatinTokens }
    val hasSharedSeriesVersion =
        a.seriesVersions.any { (series, versionsA) ->
            val versionsB = b.seriesVersions[series]
            versionsB != null && versionsA.intersect(versionsB).isNotEmpty()
        }
    val hasModelAnchor =
        sharedAnchors.any { DIGIT_REGEX.containsMatchIn(it) } || hasSharedSeriesVersion
    val intersection = sharedLatin + sharedCjk
    val union = a.combinedSize + b.combinedSize - intersection
    if (union <= 0) return false
    val jaccard = intersection.toDouble() / union.toDouble()
    val minSize = minOf(a.combinedSize, b.combinedSize)
    val containment = if (minSize > 0) intersection.toDouble() / minSize.toDouble() else 0.0

    // Channel 2: Direct title similarity (loosened for rewritten Chinese/bilingual headlines)
    if (intersection >= 3 && jaccard >= 0.33) return true
    if (intersection >= 4 && sharedLatin >= 1 && containment >= 0.45 && jaccard >= 0.24) return true
    if (intersection >= 5 && containment >= 0.52 && jaccard >= 0.25) return true

    val hasBothSummaries = summaryA.combinedSize > 0 && summaryB.combinedSize > 0
    val sharedSummaryLatin =
        if (hasBothSummaries) summaryA.latinTokens.count { it in summaryB.latinTokens } else 0
    val sharedSummaryCjk =
        if (hasBothSummaries) summaryA.cjkBigrams.count { it in summaryB.cjkBigrams } else 0
    val sharedSummaryAnchors =
        if (hasBothSummaries) {
            summaryA.anchorLatinTokens.count { it in summaryB.anchorLatinTokens }
        } else {
            0
        }
    val sharedSummary = sharedSummaryLatin + sharedSummaryCjk
    val summaryUnion =
        if (hasBothSummaries) summaryA.combinedSize + summaryB.combinedSize - sharedSummary else 0
    val summaryJaccard =
        if (summaryUnion > 0) sharedSummary.toDouble() / summaryUnion.toDouble() else 0.0

    // Channel 3: Strong entity-anchor or series-version model match
    if (
        sharedAnchors.size >= 2 &&
            (hasModelAnchor || sharedCjk >= 1 || sharedLatin >= 3 || sharedSummary >= 2)
    ) {
        return true
    }
    if (
        (sharedAnchors.size >= 1 || hasSharedSeriesVersion) &&
            hasModelAnchor &&
            (sharedCjk >= 2 || (sharedCjk >= 1 && sharedSummary >= 2))
    ) {
        return true
    }

    // Channel 4: Gray-zone title + summary cross-verification
    if (
        intersection >= 2 &&
            (sharedAnchors.isNotEmpty() || sharedCjk >= 2) &&
            ((sharedSummary >= 5 && summaryJaccard >= 0.16) ||
                (sharedSummary >= 4 && sharedSummaryAnchors >= 2))
    ) {
        return true
    }

    return false
}

private fun hasSeriesVersionConflict(a: TitleSignature, b: TitleSignature): Boolean =
    a.seriesVersions.any { (series, versionsA) ->
        val versionsB = b.seriesVersions[series]
        versionsB != null && versionsA.intersect(versionsB).isEmpty()
    }

private fun extractTitleSignature(rawTitle: String): TitleSignature {
    val halfWidth = toHalfWidthAscii(rawTitle).lowercase()
    val cleaned =
        halfWidth
            .replace(LEADING_NOISE_TAG_REGEX, "")
            .replace(BRACKETED_MEDIA_TAG_REGEX, " ")
            .replace(TRAILING_SOURCE_TAG_REGEX, "")
            .trim()
    val isDigest = DIGEST_BOILERPLATE_KEYWORDS.any { cleaned.contains(it) }
    if (isDigest) {
        return TitleSignature(
            isDigestBoilerplate = true,
            latinTokens = emptySet(),
            anchorLatinTokens = emptySet(),
            cjkBigrams = emptySet(),
            seriesVersions = emptyMap(),
        )
    }

    val latinTokens = extractLatinTokens(cleaned)
    val anchorLatinTokens = extractAnchorLatinTokens(latinTokens)
    val cjkBigrams = extractCjkBigrams(cleaned)
    val seriesVersions = extractSeriesVersions(cleaned)

    return TitleSignature(
        isDigestBoilerplate = false,
        latinTokens = latinTokens,
        anchorLatinTokens = anchorLatinTokens,
        cjkBigrams = cjkBigrams,
        seriesVersions = seriesVersions,
    )
}

private fun extractSummarySignature(
    rawSummary: String?,
    titleNormalizer: (String) -> String,
): SummarySignature {
    val stripped =
        rawSummary
            ?.replace(HTML_TAG_REGEX, " ")
            ?.trim()
            ?.take(MAX_SUMMARY_CHARS)
            .orEmpty()
    if (stripped.isEmpty()) return SummarySignature.Empty
    val normalized = toHalfWidthAscii(titleNormalizer(stripped)).lowercase()
    val latinTokens = extractLatinTokens(normalized)
    val anchorLatinTokens = extractAnchorLatinTokens(latinTokens)
    val cjkBigrams = extractCjkBigrams(normalized)
    if (latinTokens.isEmpty() && cjkBigrams.isEmpty()) return SummarySignature.Empty
    return SummarySignature(
        latinTokens = latinTokens,
        anchorLatinTokens = anchorLatinTokens,
        cjkBigrams = cjkBigrams,
    )
}

private fun extractLatinTokens(text: String): Set<String> =
    LATIN_TOKEN_REGEX.findAll(text)
        .map { it.value }
        .filter { it.length >= 2 && it !in LATIN_STOPWORDS }
        .toSet()

private fun extractAnchorLatinTokens(latinTokens: Set<String>): Set<String> =
    latinTokens
        .filter { token ->
            token !in GENERIC_LATIN_TOKENS &&
                !PURE_NUMBER_REGEX.matches(token) &&
                (token.length >= 3 ||
                    (DIGIT_REGEX.containsMatchIn(token) && LETTER_REGEX.containsMatchIn(token)))
        }
        .toSet()

private fun extractCjkBigrams(text: String): Set<String> {
    val cjkBigrams = HashSet<String>()
    CJK_RUN_REGEX.findAll(text).forEach { match ->
        val run = match.value
        if (run.length >= 2) {
            for (i in 0 until run.length - 1) {
                val bigram = run.substring(i, i + 2)
                if (bigram !in CJK_STOP_BIGRAMS) {
                    cjkBigrams += bigram
                }
            }
        }
    }
    return cjkBigrams
}

private fun extractSeriesVersions(text: String): Map<String, Set<String>> {
    val result = HashMap<String, MutableSet<String>>()
    ATTACHED_SERIES_VERSION_REGEX.findAll(text).forEach { match ->
        val whole = match.value.replace("-", "").replace("_", "")
        if (whole in IGNORED_VERSION_TOKENS) return@forEach
        val series = match.groupValues[1]
        val version = match.groupValues[2]
        result.getOrPut(series) { HashSet() } += version
    }
    SPACED_SERIES_VERSION_REGEX.findAll(text).forEach { match ->
        val rawSeries = match.groupValues[1]
        val version = match.groupValues[2]
        val isCjk = rawSeries.any { it.code in 0x4E00..0x9FFF }
        val series =
            if (isCjk) {
                val tail2 = rawSeries.takeLast(2)
                if (
                    tail2 in NON_PRODUCT_CJK_PREFIXES ||
                        tail2.last() in NON_PRODUCT_CJK_PREFIX_ENDINGS
                ) {
                    return@forEach
                }
                tail2
            } else {
                if (rawSeries in LATIN_STOPWORDS) return@forEach
                rawSeries
            }
        result.getOrPut(series) { HashSet() } += version
    }
    return result
}

private fun toHalfWidthAscii(input: String): String =
    buildString(input.length) {
        for (ch in input) {
            val code = ch.code
            when {
                code == 0x3000 -> append(' ')
                code in 0xFF01..0xFF5E -> append((code - 0xFEE0).toChar())
                else -> append(ch)
            }
        }
    }
