package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

const val AZURE_F0_MONTHLY_FREE_CHARS = 500_000L

enum class AiUsageFeature {
    SUMMARY,
    TRANSLATION,
    CHAT,
    DAILY_BRIEF,
    COMMUTE_BRIEF,
}

enum class AiUsageTimeRange {
    TODAY,
    THIS_MONTH,
    ALL_TIME,
}

data class LlmUsageBucket(
    val dateKey: String,
    val feature: AiUsageFeature,
    val model: String,
    val requestCount: Long = 0L,
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val estimatedRequestCount: Long = 0L,
) {
    val totalTokens: Long
        get() = promptTokens + completionTokens
}

data class TtsUsageBucket(
    val dateKey: String,
    val region: String,
    val voiceName: String,
    val requestCount: Long = 0L,
    val synthesizedChars: Long = 0L,
    val cacheHitCount: Long = 0L,
    val cacheSavedChars: Long = 0L,
)

data class AiUsageSnapshot(
    val llmBuckets: List<LlmUsageBucket> = emptyList(),
    val ttsBuckets: List<TtsUsageBucket> = emptyList(),
)

data class FeatureUsageBreakdown(
    val feature: AiUsageFeature,
    val requestCount: Long,
    val promptTokens: Long,
    val completionTokens: Long,
) {
    val totalTokens: Long
        get() = promptTokens + completionTokens
}

data class ModelUsageBreakdown(
    val model: String,
    val requestCount: Long,
    val promptTokens: Long,
    val completionTokens: Long,
) {
    val totalTokens: Long
        get() = promptTokens + completionTokens
}

data class AiUsageSummary(
    val range: AiUsageTimeRange = AiUsageTimeRange.THIS_MONTH,
    val llmRequestCount: Long = 0L,
    val llmPromptTokens: Long = 0L,
    val llmCompletionTokens: Long = 0L,
    val llmEstimatedRequestCount: Long = 0L,
    val byFeature: List<FeatureUsageBreakdown> = emptyList(),
    val byModel: List<ModelUsageBreakdown> = emptyList(),
    val ttsRequestCount: Long = 0L,
    val ttsSynthesizedChars: Long = 0L,
    val ttsCacheHitCount: Long = 0L,
    val ttsCacheSavedChars: Long = 0L,
    val azureMonthlyCharsUsed: Long = 0L,
) {
    val llmTotalTokens: Long
        get() = llmPromptTokens + llmCompletionTokens

    val azureMonthlyQuotaProgress: Float
        get() = (azureMonthlyCharsUsed.toFloat() / AZURE_F0_MONTHLY_FREE_CHARS.toFloat()).coerceIn(0f, 1f)
}

@Singleton
class AiUsageStatsStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val gson = Gson()
    private val lock = Any()
    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    fun recordLlmUsage(
        feature: AiUsageFeature,
        model: String,
        promptTokens: Int,
        completionTokens: Int,
        isEstimated: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val safePrompt = promptTokens.coerceAtLeast(0).toLong()
        val safeCompletion = completionTokens.coerceAtLeast(0).toLong()
        val normalizedModel = model.trim().ifBlank { "unknown" }
        val dateKey = formatDateKey(nowMillis)

        synchronized(lock) {
            val current = loadInternal()
            val list = current.llmBuckets.toMutableList()
            val idx =
                list.indexOfFirst {
                    it.dateKey == dateKey && it.feature == feature && it.model == normalizedModel
                }
            if (idx >= 0) {
                val old = list[idx]
                list[idx] =
                    old.copy(
                        requestCount = old.requestCount + 1L,
                        promptTokens = old.promptTokens + safePrompt,
                        completionTokens = old.completionTokens + safeCompletion,
                        estimatedRequestCount =
                            old.estimatedRequestCount + if (isEstimated) 1L else 0L,
                    )
            } else {
                list.add(
                    LlmUsageBucket(
                        dateKey = dateKey,
                        feature = feature,
                        model = normalizedModel,
                        requestCount = 1L,
                        promptTokens = safePrompt,
                        completionTokens = safeCompletion,
                        estimatedRequestCount = if (isEstimated) 1L else 0L,
                    )
                )
            }
            val pruned = pruneOldBuckets(current.copy(llmBuckets = list), nowMillis)
            saveInternal(pruned)
            _revision.value++
        }
    }

    fun recordTtsSynthesis(
        region: String,
        voiceName: String,
        charCount: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val safeChars = charCount.coerceAtLeast(0).toLong()
        if (safeChars == 0L) return
        updateTtsBucket(
            region = region,
            voiceName = voiceName,
            nowMillis = nowMillis,
        ) { old ->
            old.copy(
                requestCount = old.requestCount + 1L,
                synthesizedChars = old.synthesizedChars + safeChars,
            )
        }
    }

    fun recordTtsCacheHit(
        region: String,
        voiceName: String,
        charCount: Int,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val safeChars = charCount.coerceAtLeast(0).toLong()
        if (safeChars == 0L) return
        updateTtsBucket(
            region = region,
            voiceName = voiceName,
            nowMillis = nowMillis,
        ) { old ->
            old.copy(
                cacheHitCount = old.cacheHitCount + 1L,
                cacheSavedChars = old.cacheSavedChars + safeChars,
            )
        }
    }

    fun loadSnapshot(): AiUsageSnapshot = synchronized(lock) { loadInternal() }

    fun summarize(
        range: AiUsageTimeRange,
        nowMillis: Long = System.currentTimeMillis(),
    ): AiUsageSummary = summarizeAiUsage(loadSnapshot(), range, nowMillis)

    fun clearAll() {
        synchronized(lock) {
            saveInternal(AiUsageSnapshot())
            _revision.value++
        }
    }

    private fun updateTtsBucket(
        region: String,
        voiceName: String,
        nowMillis: Long,
        transform: (TtsUsageBucket) -> TtsUsageBucket,
    ) {
        val normalizedRegion = region.trim().ifBlank { "unknown" }
        val normalizedVoice = voiceName.trim().ifBlank { "unknown" }
        val dateKey = formatDateKey(nowMillis)
        synchronized(lock) {
            val current = loadInternal()
            val list = current.ttsBuckets.toMutableList()
            val idx =
                list.indexOfFirst {
                    it.dateKey == dateKey &&
                        it.region == normalizedRegion &&
                        it.voiceName == normalizedVoice
                }
            if (idx >= 0) {
                list[idx] = transform(list[idx])
            } else {
                list.add(
                    transform(
                        TtsUsageBucket(
                            dateKey = dateKey,
                            region = normalizedRegion,
                            voiceName = normalizedVoice,
                        )
                    )
                )
            }
            val pruned = pruneOldBuckets(current.copy(ttsBuckets = list), nowMillis)
            saveInternal(pruned)
            _revision.value++
        }
    }

    private fun loadInternal(): AiUsageSnapshot =
        runCatching {
            val target = file
            if (!target.isFile) return@runCatching AiUsageSnapshot()
            val parsed = gson.fromJson(target.readText(), AiUsageSnapshot::class.java)
            AiUsageSnapshot(
                llmBuckets = parsed?.llmBuckets.orEmpty(),
                ttsBuckets = parsed?.ttsBuckets.orEmpty(),
            )
        }.getOrDefault(AiUsageSnapshot())

    private fun saveInternal(snapshot: AiUsageSnapshot) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(gson.toJson(snapshot))
        }
    }

    companion object {
        private const val FILE_NAME = "ai_usage_stats.json"
        private const val MAX_RETAINED_DAYS = 180L
        private const val DAY_MILLIS = 24L * 60L * 60L * 1000L

        internal fun formatDateKey(millis: Long): String =
            SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))

        internal fun formatMonthPrefix(millis: Long): String =
            SimpleDateFormat("yyyy-MM", Locale.US).format(Date(millis))

        private fun pruneOldBuckets(snapshot: AiUsageSnapshot, nowMillis: Long): AiUsageSnapshot {
            val cutoffKey = formatDateKey(nowMillis - MAX_RETAINED_DAYS * DAY_MILLIS)
            return snapshot.copy(
                llmBuckets = snapshot.llmBuckets.filter { it.dateKey >= cutoffKey },
                ttsBuckets = snapshot.ttsBuckets.filter { it.dateKey >= cutoffKey },
            )
        }
    }
}

internal fun summarizeAiUsage(
    snapshot: AiUsageSnapshot,
    range: AiUsageTimeRange,
    nowMillis: Long = System.currentTimeMillis(),
): AiUsageSummary {
    val todayKey = AiUsageStatsStore.formatDateKey(nowMillis)
    val monthPrefix = AiUsageStatsStore.formatMonthPrefix(nowMillis)

    fun matchesRange(dateKey: String): Boolean =
        when (range) {
            AiUsageTimeRange.TODAY -> dateKey == todayKey
            AiUsageTimeRange.THIS_MONTH -> dateKey.startsWith(monthPrefix)
            AiUsageTimeRange.ALL_TIME -> true
        }

    val llmFiltered = snapshot.llmBuckets.filter { matchesRange(it.dateKey) }
    val ttsFiltered = snapshot.ttsBuckets.filter { matchesRange(it.dateKey) }
    val azureMonthlyCharsUsed =
        snapshot.ttsBuckets
            .filter { it.dateKey.startsWith(monthPrefix) }
            .sumOf { it.synthesizedChars }

    val byFeature =
        llmFiltered
            .groupBy { it.feature }
            .map { (feature, items) ->
                FeatureUsageBreakdown(
                    feature = feature,
                    requestCount = items.sumOf { it.requestCount },
                    promptTokens = items.sumOf { it.promptTokens },
                    completionTokens = items.sumOf { it.completionTokens },
                )
            }
            .sortedByDescending { it.totalTokens }

    val byModel =
        llmFiltered
            .groupBy { it.model }
            .map { (model, items) ->
                ModelUsageBreakdown(
                    model = model,
                    requestCount = items.sumOf { it.requestCount },
                    promptTokens = items.sumOf { it.promptTokens },
                    completionTokens = items.sumOf { it.completionTokens },
                )
            }
            .sortedByDescending { it.totalTokens }

    return AiUsageSummary(
        range = range,
        llmRequestCount = llmFiltered.sumOf { it.requestCount },
        llmPromptTokens = llmFiltered.sumOf { it.promptTokens },
        llmCompletionTokens = llmFiltered.sumOf { it.completionTokens },
        llmEstimatedRequestCount = llmFiltered.sumOf { it.estimatedRequestCount },
        byFeature = byFeature,
        byModel = byModel,
        ttsRequestCount = ttsFiltered.sumOf { it.requestCount },
        ttsSynthesizedChars = ttsFiltered.sumOf { it.synthesizedChars },
        ttsCacheHitCount = ttsFiltered.sumOf { it.cacheHitCount },
        ttsCacheSavedChars = ttsFiltered.sumOf { it.cacheSavedChars },
        azureMonthlyCharsUsed = azureMonthlyCharsUsed,
    )
}

internal fun estimateTokensFromText(text: String): Int {
    if (text.isBlank()) return 0
    var cjkCount = 0
    var otherCount = 0
    for (ch in text) {
        if (ch.isWhitespace()) continue
        if (ch in '\u4E00'..'\u9FFF' || ch in '\u3400'..'\u4DBF') {
            cjkCount++
        } else {
            otherCount++
        }
    }
    return ((cjkCount * 1.2) + (otherCount / 3.8)).toInt().coerceAtLeast(1)
}

internal fun formatCompactCount(count: Long): String {
    val safe = count.coerceAtLeast(0L)
    return when {
        safe >= 1_000_000L -> String.format(Locale.US, "%.2fM", safe / 1_000_000.0)
        safe >= 10_000L -> String.format(Locale.US, "%.1fK", safe / 1_000.0)
        else -> String.format(Locale.US, "%,d", safe)
    }
}
