package me.ash.reader.ui.page.home.flow

import java.net.URI
import kotlin.math.abs
import me.ash.reader.domain.model.article.ArticleFlowItem
import me.ash.reader.domain.model.article.ArticleWithFeed

private const val MAX_ACTIVE_CLUSTERS_PER_BUCKET = 120
private const val MAX_CLUSTER_TIME_DIFF_MS = 24L * 60L * 60L * 1000L
private const val MAX_SUMMARY_CHARS = 240

private val TRACKING_QUERY_PARAMS =
    setOf("ref", "source", "spm", "from", "share", "fbclid", "gclid", "s")

private val LEADING_NOISE_TAG_REGEX =
    Regex("""^\s*(?:[【\[](?:快讯|突发|独家|视频|图集|直播|转载|观点|专栏|深度|breaking|update|exclusive|video|watch)[】\]]\s*|(?:快讯|突发|独家|breaking|update|exclusive)\s*[：:|｜]\s*)+""", RegexOption.IGNORE_CASE)

private val BRACKETED_MEDIA_TAG_REGEX =
    Regex("""[【\[](?:视频|组图|多图|直播|广告|推广|转载|附链接|video|audio|podcast)[】\]]""", RegexOption.IGNORE_CASE)

private val TRAILING_SOURCE_TAG_REGEX =
    Regex("""\s*(?:-|—|–|\||｜)\s*[\u4e00-\u9fffA-Za-z0-9·]{2,12}\s*$""")

private val LEADING_BYLINE_DATE_REGEX =
    Regex("""^\s*[\u4e00-\u9fffA-Za-z0-9·]{2,12}\s*\d{1,2}\s*月\s*\d{1,2}\s*日(?:消息|电|讯)?\s*[，,：:]\s*""")

private val HTML_TAG_REGEX = Regex("""<[^>]*>""")
private val LATIN_TOKEN_REGEX = Regex("""[a-z0-9]+(?:[._-][a-z0-9]+)*""")
private val LATIN_SPLIT_REGEX = Regex("""[-_.]""")
private val GLUED_ALPHA_DIGIT_REGEX = Regex("""^([a-z]+)(\d+[a-z]?)$""")
private val CJK_RUN_REGEX = Regex("""[\u4e00-\u9fff]+""")
private val DIGIT_REGEX = Regex("""\d""")
private val LETTER_REGEX = Regex("""[a-z]""")
private val PURE_NUMBER_REGEX = Regex("""^\d+(?:[._-]\d+)*$""")

private val ATTACHED_SERIES_VERSION_REGEX =
    Regex("""(?<![a-z0-9])([a-z]{1,10})[-_.]?(\d+(?:\.\d+)*[a-z]?)(?![a-z0-9])""")

private val SPACED_SERIES_VERSION_REGEX =
    Regex(
        """([a-z]{2,14}|[\u4e00-\u9fff]{2,4})\s*(\d{1,3}(?:\.\d+)?)(?![\d.]|\s*(?:元|万|亿|美元|美金|港币|欧元|日元|%|折|月|日|号|年|小时|分钟|秒|天(?![下气然])|周(?![边期])|岁|人|台|辆|部(?![署门分位落队])|家(?![长庭])|款(?![式项])|nm|gb|tb|mb|kb|w|hz|khz|mhz|ghz|mah|mp|mm|cm|kg|km|fps|k\b))"""
    )

private val IGNORED_VERSION_TOKENS =
    setOf("mp3", "mp4", "h264", "h265", "utf8", "b2b", "b2c", "c2c", "k8s", "p2p", "w3c")

private val NON_PRODUCT_CJK_PREFIX_ENDINGS =
    setOf('约', '近', '超', '破', '达', '共', '仅', '满', '至', '从', '将', '已', '为', '有', '含', '比', '较', '增', '涨', '跌', '降', '高', '低', '前', '后', '新', '到', '在', '于', '和', '与', '或', '按', '每', '售', '价', '升', '快', '慢', '多', '少', '长', '短', '重', '轻', '厚', '薄', '大', '小', '充', '补', '跑', '航', '看', '用', '测', '买', '卖', '赚', '亏', '花', '省', '送', '扣', '减', '加', '乘', '除', '第', '倍', '期', '轮', '条', '篇', '项', '位', '名', '组', '批', '次', '年', '月', '日')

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
        "3d",
        "4k",
        "5g",
        "6g",
        "8k",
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

private val CJK_FUNCTION_CHARS =
    setOf(
        '的', '了', '着', '过', '在', '是', '有', '和', '与', '及', '或', '把', '被', '给', '对',
        '为', '以', '于', '从', '向', '到', '等', '也', '都', '就', '才', '又', '再', '仍', '更',
        '很', '最', '太', '已', '正', '将', '可', '能', '会', '要', '想', '让', '使', '称', '说',
        '谈', '看', '这', '那', '其', '该', '此', '某', '每', '各', '吗', '呢', '吧', '啊', '呀',
        '哦', '嘛', '之', '而', '并', '且', '但', '却', '因', '所', '如', '若', '则', '即', '非',
        '无', '不', '没', '未',
    )

private val CJK_GENERIC_WORDS =
    setOf(
        "消息", "报道", "获悉", "据悉", "日前", "近日", "今日", "今天", "昨天", "昨日",
        "明天", "明年", "今年", "去年", "目前", "未来", "此前", "最新", "官方", "网友",
        "热议", "关注", "引发", "快讯", "独家", "重磅", "突发", "正式", "宣布", "发布",
        "推出", "曝光", "表示", "回应", "预计", "即将", "已经", "开始", "全新", "迎来",
        "开启", "上线", "亮相", "公布", "揭晓", "定档", "开售", "首发", "支持", "采用",
        "搭载", "升级", "更新", "推送", "优化", "提升", "突破", "增长", "下降", "上涨",
        "下跌", "超过", "达到", "实现", "完成", "打造", "推进", "全面", "首次", "再次",
        "大幅", "显著", "持续", "加速", "接入", "功能", "系统", "技术", "方案", "产品",
        "服务", "用户", "行业", "市场", "公司", "企业", "平台", "内容", "信息", "数据",
        "版本", "体验", "评测", "实测", "对比", "解读", "分析", "报告", "研究", "调查",
        "趋势", "发展", "变化", "全球", "国内", "国行", "海外", "中国", "美国", "媒体",
        "外媒", "透露", "确认", "否认", "指出", "强调", "显示", "表明", "售价", "价格",
        "起售", "报价", "分钟", "小时", "公里", "电池", "续航", "性能", "表现", "能力",
        "水平", "规模", "数量", "比例", "时间", "周期", "进展", "问题", "架构", "领域",
        "场景", "生态", "战略", "合作", "计划", "目标", "重点", "核心", "主要", "部分",
        "多个", "多家", "多款", "一代", "新代", "新款", "新机", "旗舰", "主打", "旗下",
        "测试", "灰度", "深度", "思考", "预告", "来了", "开源", "闭源", "模型", "代码",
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
    val latinKeywords: Set<String>,
    val cjkChunks: List<String>,
    val seriesVersions: Map<String, Set<String>>,
)

private data class SummarySignature(
    val latinKeywords: Set<String>,
    val cjkChunks: List<String>,
) {
    val isEmpty: Boolean = latinKeywords.isEmpty() && cjkChunks.isEmpty()

    companion object {
        val Empty = SummarySignature(emptySet(), emptyList())
    }
}

private data class SpanCandidate(
    val aIdx: Int,
    val aStart: Int,
    val bIdx: Int,
    val bStart: Int,
    val text: String,
)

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

    // Rule 1: Compatible product-version series match (e.g. iOS 18.2 vs iOS 18, GPT-5.2 vs GPT-5, 小米 15 vs 小米15)
    if (countCompatibleSharedSeriesVersions(a, b) >= 1) return true

    val sharedLatinCount = a.latinKeywords.count { it in b.latinKeywords }
    val sharedCjkWeight = computeSharedCjkKeywordWeight(a.cjkChunks, b.cjkChunks)
    val titleKeywordWeight = sharedLatinCount + sharedCjkWeight

    // Rule 2: At least 2 distinct shared keywords/nouns (or 1 compound 4+ char CJK noun)
    if (titleKeywordWeight >= 2) return true

    // Rule 3: Single title keyword assisted by >= 2 shared summary keywords
    if (titleKeywordWeight >= 1 && !summaryA.isEmpty && !summaryB.isEmpty) {
        val sharedSummaryLatin = summaryA.latinKeywords.count { it in summaryB.latinKeywords }
        val sharedSummaryCjk = computeSharedCjkKeywordWeight(summaryA.cjkChunks, summaryB.cjkChunks)
        if (sharedSummaryLatin + sharedSummaryCjk >= 2) return true
    }

    return false
}

private fun areVersionsCompatible(v1: String, v2: String): Boolean {
    if (v1 == v2) return true
    return v1.startsWith("$v2.") || v2.startsWith("$v1.")
}

private fun hasSeriesVersionConflict(a: TitleSignature, b: TitleSignature): Boolean =
    a.seriesVersions.any { (series, versionsA) ->
        val versionsB = b.seriesVersions[series]
        versionsB != null &&
            versionsA.none { va -> versionsB.any { vb -> areVersionsCompatible(va, vb) } }
    }

private fun countCompatibleSharedSeriesVersions(a: TitleSignature, b: TitleSignature): Int =
    a.seriesVersions.count { (series, versionsA) ->
        val versionsB = b.seriesVersions[series]
        versionsB != null &&
            versionsA.any { va -> versionsB.any { vb -> areVersionsCompatible(va, vb) } }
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
            latinKeywords = emptySet(),
            cjkChunks = emptyList(),
            seriesVersions = emptyMap(),
        )
    }

    return TitleSignature(
        isDigestBoilerplate = false,
        latinKeywords = extractLatinKeywords(cleaned),
        cjkChunks = extractCjkContentChunks(cleaned),
        seriesVersions = extractSeriesVersions(cleaned),
    )
}

private fun extractSummarySignature(
    rawSummary: String?,
    titleNormalizer: (String) -> String,
): SummarySignature {
    val stripped =
        rawSummary
            ?.replace(HTML_TAG_REGEX, " ")
            ?.replace(LEADING_BYLINE_DATE_REGEX, "")
            ?.trim()
            ?.take(MAX_SUMMARY_CHARS)
            .orEmpty()
    if (stripped.isEmpty()) return SummarySignature.Empty
    val normalized = toHalfWidthAscii(titleNormalizer(stripped)).lowercase()
    val latinKeywords = extractLatinKeywords(normalized)
    val cjkChunks = extractCjkContentChunks(normalized)
    if (latinKeywords.isEmpty() && cjkChunks.isEmpty()) return SummarySignature.Empty
    return SummarySignature(
        latinKeywords = latinKeywords,
        cjkChunks = cjkChunks,
    )
}

private fun extractLatinKeywords(text: String): Set<String> {
    val result = HashSet<String>()
    LATIN_TOKEN_REGEX.findAll(text).forEach { match ->
        val raw = match.value
        val compact = raw.replace("-", "").replace("_", "")
        if (compact in IGNORED_VERSION_TOKENS) return@forEach

        raw.split(LATIN_SPLIT_REGEX).forEach { part ->
            if (part.length < 2) return@forEach
            if (PURE_NUMBER_REGEX.matches(part)) return@forEach
            if (part in LATIN_STOPWORDS || part in GENERIC_LATIN_TOKENS || part in IGNORED_VERSION_TOKENS) {
                return@forEach
            }

            val gluedMatch = GLUED_ALPHA_DIGIT_REGEX.matchEntire(part)
            if (gluedMatch != null) {
                val alphaPrefix = gluedMatch.groupValues[1]
                if (
                    alphaPrefix.length >= 3 &&
                        alphaPrefix !in LATIN_STOPWORDS &&
                        alphaPrefix !in GENERIC_LATIN_TOKENS
                ) {
                    result += alphaPrefix
                }
                if (LETTER_REGEX.containsMatchIn(part) && DIGIT_REGEX.containsMatchIn(part)) {
                    result += part
                }
            } else {
                result += part
            }
        }
    }
    return result
}

private fun extractCjkContentChunks(text: String): List<String> {
    val chunks = ArrayList<String>()
    CJK_RUN_REGEX.findAll(text).forEach { match ->
        val run = match.value
        var start = 0
        for (i in run.indices) {
            if (run[i] in CJK_FUNCTION_CHARS) {
                if (i - start >= 2) {
                    chunks += run.substring(start, i)
                }
                start = i + 1
            }
        }
        if (run.length - start >= 2) {
            chunks += run.substring(start, run.length)
        }
    }
    return chunks
}

private fun computeSharedCjkKeywordWeight(
    chunksA: List<String>,
    chunksB: List<String>,
): Int {
    if (chunksA.isEmpty() || chunksB.isEmpty()) return 0
    val candidates = ArrayList<SpanCandidate>()
    for (aIdx in chunksA.indices) {
        val chunkA = chunksA[aIdx]
        for (bIdx in chunksB.indices) {
            val chunkB = chunksB[bIdx]
            val maxLen = minOf(chunkA.length, chunkB.length)
            var aStart = 0
            while (aStart <= chunkA.length - 2) {
                var bestLen = 0
                var bestBStart = -1
                var bStart = 0
                while (bStart <= chunkB.length - 2) {
                    var len = 0
                    val limit = minOf(maxLen, chunkA.length - aStart, chunkB.length - bStart)
                    while (len < limit && chunkA[aStart + len] == chunkB[bStart + len]) {
                        len++
                    }
                    if (len >= 2 && len > bestLen) {
                        bestLen = len
                        bestBStart = bStart
                    }
                    bStart++
                }
                if (bestLen >= 2) {
                    val rawSpan = chunkA.substring(aStart, aStart + bestLen)
                    val trimmed = trimGenericEdges(aIdx, aStart, bIdx, bestBStart, rawSpan)
                    if (trimmed != null) {
                        candidates += trimmed
                    }
                    aStart += 1
                } else {
                    aStart++
                }
            }
        }
    }
    if (candidates.isEmpty()) return 0

    candidates.sortByDescending { it.text.length }
    val usedA = Array(chunksA.size) { BooleanArray(chunksA[it].length) }
    val usedB = Array(chunksB.size) { BooleanArray(chunksB[it].length) }
    val countedTexts = HashSet<String>()
    var weight = 0
    for (span in candidates) {
        val len = span.text.length
        if (span.text in countedTexts) continue
        var overlaps = false
        for (k in 0 until len) {
            if (usedA[span.aIdx][span.aStart + k] || usedB[span.bIdx][span.bStart + k]) {
                overlaps = true
                break
            }
        }
        if (overlaps) continue
        for (k in 0 until len) {
            usedA[span.aIdx][span.aStart + k] = true
            usedB[span.bIdx][span.bStart + k] = true
        }
        countedTexts += span.text
        weight += if (len >= 4) 2 else 1
    }
    return weight
}

private fun trimGenericEdges(
    aIdx: Int,
    aStart: Int,
    bIdx: Int,
    bStart: Int,
    rawSpan: String,
): SpanCandidate? {
    var left = 0
    var right = rawSpan.length
    while (right - left >= 2) {
        val head = rawSpan.substring(left, left + 2)
        if (head in CJK_GENERIC_WORDS) {
            left += 2
        } else {
            break
        }
    }
    while (right - left >= 2) {
        val tail = rawSpan.substring(right - 2, right)
        if (tail in CJK_GENERIC_WORDS) {
            right -= 2
        } else {
            break
        }
    }
    if (right - left < 2) return null
    val text = rawSpan.substring(left, right)
    if (text in CJK_GENERIC_WORDS) return null
    return SpanCandidate(
        aIdx = aIdx,
        aStart = aStart + left,
        bIdx = bIdx,
        bStart = bStart + left,
        text = text,
    )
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
