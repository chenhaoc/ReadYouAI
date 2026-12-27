package me.ash.reader.ui.page.home.flow

import java.net.URI
import kotlin.math.abs
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed

private const val MAX_ACTIVE_CLUSTERS_PER_BUCKET = 80
private const val MAX_CLUSTER_TIME_DIFF_MS = 24L * 60L * 60L * 1000L

private val TRACKING_QUERY_PARAMS =
    setOf("ref", "source", "spm", "from", "share", "fbclid", "gclid", "s")

private val LEADING_NOISE_TAG_REGEX =
    Regex("""^\s*(?:[【\[](?:快讯|突发|独家|视频|图集|直播|转载|观点|专栏|深度|breaking|update|exclusive|video|watch)[】\]]\s*|(?:快讯|突发|独家|breaking|update|exclusive)\s*[：:|｜]\s*)+""", RegexOption.IGNORE_CASE)

private val BRACKETED_MEDIA_TAG_REGEX =
    Regex("""[【\[](?:视频|组图|多图|直播|广告|推广|转载|附链接|video|audio|podcast)[】\]]""", RegexOption.IGNORE_CASE)

private val LATIN_TOKEN_REGEX = Regex("""[a-z0-9]+(?:[._-][a-z0-9]+)*""")
private val CJK_RUN_REGEX = Regex("""[\u4e00-\u9fff]+""")
private val DIGIT_REGEX = Regex("""\d""")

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
    val cjkBigrams: Set<String>,
    val versionNumbers: Set<String>,
) {
    val combinedSize: Int = latinTokens.size + cjkBigrams.size
}

private class ActiveCluster(
    val primaryId: String,
    val primaryTimeMillis: Long,
    val canonicalUrl: String?,
    val signature: TitleSignature,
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
                val displayTitle =
                    if (feed.isTranslationEnabled) {
                        resolveTranslatedListPreview(
                            translationBlocks = article.translationBlocksZh,
                            fallbackTitle = article.title,
                            fallbackDescription = article.shortDescription,
                        ).title
                    } else {
                        article.title
                    }
                val canonicalUrl = canonicalizeArticleUrl(article.link)
                val signature = extractTitleSignature(titleNormalizer(displayTitle))
                val articleTime = article.date.time

                var matchedCluster: ActiveCluster? = null
                for (cluster in activeClusters.asReversed()) {
                    if (feed.id in cluster.feedIds) continue
                    if (abs(articleTime - cluster.primaryTimeMillis) > MAX_CLUSTER_TIME_DIFF_MS) {
                        continue
                    }
                    if (isClusterMatch(cluster, canonicalUrl, signature)) {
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
): Boolean {
    if (candidateUrl != null && cluster.canonicalUrl != null && candidateUrl == cluster.canonicalUrl) {
        return true
    }
    return areTitleSignaturesSimilar(cluster.signature, candidateSig)
}

private fun areTitleSignaturesSimilar(a: TitleSignature, b: TitleSignature): Boolean {
    if (a.isDigestBoilerplate || b.isDigestBoilerplate) return false
    val validA = a.combinedSize >= 4 || a.latinTokens.size >= 3
    val validB = b.combinedSize >= 4 || b.latinTokens.size >= 3
    if (!validA || !validB) return false

    val sharedLatin = a.latinTokens.count { it in b.latinTokens }
    val sharedCjk = a.cjkBigrams.count { it in b.cjkBigrams }
    val intersection = sharedLatin + sharedCjk
    if (intersection < 3) return false

    val union = a.combinedSize + b.combinedSize - intersection
    if (union <= 0) return false
    val jaccard = intersection.toDouble() / union.toDouble()
    val minSize = minOf(a.combinedSize, b.combinedSize)
    val containment = intersection.toDouble() / minSize.toDouble()

    if (
        a.versionNumbers.isNotEmpty() &&
            b.versionNumbers.isNotEmpty() &&
            a.versionNumbers.intersect(b.versionNumbers).isEmpty()
    ) {
        return false
    }

    return jaccard >= 0.42 || (containment >= 0.62 && jaccard >= 0.28 && (sharedLatin >= 2 || sharedCjk >= 3))
}

private fun extractTitleSignature(rawTitle: String): TitleSignature {
    val halfWidth = toHalfWidthAscii(rawTitle).lowercase()
    val cleaned =
        halfWidth
            .replace(LEADING_NOISE_TAG_REGEX, "")
            .replace(BRACKETED_MEDIA_TAG_REGEX, " ")
            .trim()
    val isDigest = DIGEST_BOILERPLATE_KEYWORDS.any { cleaned.contains(it) }
    if (isDigest) {
        return TitleSignature(
            isDigestBoilerplate = true,
            latinTokens = emptySet(),
            cjkBigrams = emptySet(),
            versionNumbers = emptySet(),
        )
    }

    val latinTokens =
        LATIN_TOKEN_REGEX.findAll(cleaned)
            .map { it.value }
            .filter { it.length >= 2 && it !in LATIN_STOPWORDS }
            .toSet()

    val cjkBigrams = HashSet<String>()
    CJK_RUN_REGEX.findAll(cleaned).forEach { match ->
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

    val versionNumbers = latinTokens.filter { DIGIT_REGEX.containsMatchIn(it) }.toSet()

    return TitleSignature(
        isDigestBoilerplate = false,
        latinTokens = latinTokens,
        cjkBigrams = cjkBigrams,
        versionNumbers = versionNumbers,
    )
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
