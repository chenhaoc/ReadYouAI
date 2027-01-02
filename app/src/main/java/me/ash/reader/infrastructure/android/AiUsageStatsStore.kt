package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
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
    THIS_WEEK,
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
    val provider: String = "",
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
    val model: String = "",
)

data class ProviderUsageBreakdown(
    val provider: String,
    val requestCount: Long,
    val promptTokens: Long,
    val completionTokens: Long,
) {
    val totalTokens: Long
        get() = promptTokens + completionTokens
}

data class TtsModelUsageBreakdown(
    val model: String,
    val requestCount: Long,
    val synthesizedChars: Long,
    val cacheHitCount: Long,
    val cacheSavedChars: Long,
) {
    val totalEffectiveChars: Long
        get() = synthesizedChars + cacheSavedChars
}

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

data class LlmSubDayUsage(
    val dateKey: String,
    val requestCount: Long,
    val promptTokens: Long,
    val completionTokens: Long,
) {
    val totalTokens: Long
        get() = promptTokens + completionTokens
}

data class LlmPeriodUsage(
    val key: String,
    val shortLabel: String,
    val fullLabel: String,
    val isFuture: Boolean = false,
    val requestCount: Long = 0L,
    val promptTokens: Long = 0L,
    val completionTokens: Long = 0L,
    val estimatedRequestCount: Long = 0L,
    val byFeature: List<FeatureUsageBreakdown> = emptyList(),
    val byModel: List<ModelUsageBreakdown> = emptyList(),
    val byProvider: List<ProviderUsageBreakdown> = emptyList(),
    val subDays: List<LlmSubDayUsage> = emptyList(),
) {
    val totalTokens: Long
        get() = promptTokens + completionTokens
}

data class TtsSubDayUsage(
    val dateKey: String,
    val requestCount: Long,
    val synthesizedChars: Long,
    val cacheHitCount: Long,
    val cacheSavedChars: Long,
)

data class TtsProviderUsageBreakdown(
    val providerId: String,
    val requestCount: Long,
    val synthesizedChars: Long,
    val cacheHitCount: Long,
    val cacheSavedChars: Long,
) {
    val totalEffectiveChars: Long
        get() = synthesizedChars + cacheSavedChars
}

data class TtsPeriodUsage(
    val key: String,
    val shortLabel: String,
    val fullLabel: String,
    val isFuture: Boolean = false,
    val requestCount: Long = 0L,
    val synthesizedChars: Long = 0L,
    val cacheHitCount: Long = 0L,
    val cacheSavedChars: Long = 0L,
    val byProvider: List<TtsProviderUsageBreakdown> = emptyList(),
    val subDays: List<TtsSubDayUsage> = emptyList(),
)

data class AiUsageSummary(
    val range: AiUsageTimeRange = AiUsageTimeRange.THIS_MONTH,
    val llmRequestCount: Long = 0L,
    val llmPromptTokens: Long = 0L,
    val llmCompletionTokens: Long = 0L,
    val llmEstimatedRequestCount: Long = 0L,
    val byFeature: List<FeatureUsageBreakdown> = emptyList(),
    val byModel: List<ModelUsageBreakdown> = emptyList(),
    val byProvider: List<ProviderUsageBreakdown> = emptyList(),
    val llmSeries: List<LlmPeriodUsage> = emptyList(),
    val ttsRequestCount: Long = 0L,
    val ttsSynthesizedChars: Long = 0L,
    val ttsCacheHitCount: Long = 0L,
    val ttsCacheSavedChars: Long = 0L,
    val ttsByProvider: List<TtsProviderUsageBreakdown> = emptyList(),
    val ttsByModel: List<TtsModelUsageBreakdown> = emptyList(),
    val ttsSeries: List<TtsPeriodUsage> = emptyList(),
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
        provider: String = "",
    ) {
        val safePrompt = promptTokens.coerceAtLeast(0).toLong()
        val safeCompletion = completionTokens.coerceAtLeast(0).toLong()
        val normalizedModel = model.trim().ifBlank { "unknown" }
        val normalizedProvider = provider.trim().lowercase()
        val dateKey = formatDateKey(nowMillis)

        synchronized(lock) {
            val current = loadInternal()
            val list = current.llmBuckets.toMutableList()
            val idx =
                list.indexOfFirst {
                    it.dateKey == dateKey &&
                        it.feature == feature &&
                        it.model == normalizedModel &&
                        it.provider == normalizedProvider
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
                        provider = normalizedProvider,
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
        model: String = "",
    ) {
        val safeChars = charCount.coerceAtLeast(0).toLong()
        if (safeChars == 0L) return
        updateTtsBucket(
            region = region,
            voiceName = voiceName,
            model = model,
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
        model: String = "",
    ) {
        val safeChars = charCount.coerceAtLeast(0).toLong()
        if (safeChars == 0L) return
        updateTtsBucket(
            region = region,
            voiceName = voiceName,
            model = model,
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
        model: String,
        nowMillis: Long,
        transform: (TtsUsageBucket) -> TtsUsageBucket,
    ) {
        val normalizedRegion = region.trim().ifBlank { "unknown" }
        val normalizedVoice = voiceName.trim().ifBlank { "unknown" }
        val normalizedModel = model.trim()
        val dateKey = formatDateKey(nowMillis)
        synchronized(lock) {
            val current = loadInternal()
            val list = current.ttsBuckets.toMutableList()
            val idx =
                list.indexOfFirst {
                    it.dateKey == dateKey &&
                        it.region == normalizedRegion &&
                        it.voiceName == normalizedVoice &&
                        it.model == normalizedModel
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
                            model = normalizedModel,
                        )
                    )
                )
            }
            val pruned = pruneOldBuckets(current.copy(ttsBuckets = list), nowMillis)
            saveInternal(pruned)
            _revision.value++
        }
    }

    @Suppress("USELESS_ELVIS")
    private fun loadInternal(): AiUsageSnapshot =
        runCatching {
            val target = file
            if (!target.isFile) return@runCatching AiUsageSnapshot()
            val parsed = gson.fromJson(target.readText(), AiUsageSnapshot::class.java)
            AiUsageSnapshot(
                llmBuckets = parsed?.llmBuckets.orEmpty().map { it.copy(provider = it.provider ?: "") },
                ttsBuckets = parsed?.ttsBuckets.orEmpty().map { it.copy(model = it.model ?: "") },
            )
        }.getOrDefault(AiUsageSnapshot())

    fun notifyTimeBoundaryRefresh() {
        synchronized(lock) {
            _revision.value++
        }
    }

    private fun saveInternal(snapshot: AiUsageSnapshot) {
        runCatching {
            val target = file
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$FILE_NAME.tmp")
            val json = gson.toJson(snapshot)
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                target.writeText(json)
                tmp.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "ai_usage_stats.json"
        private const val MAX_RETAINED_DAYS = 365L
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

private data class PeriodSlot(
    val key: String,
    val shortLabel: String,
    val fullLabel: String,
    val isFuture: Boolean = false,
)

private val WEEKDAY_SHORT_LABELS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

internal fun resolveLlmUsageProvider(baseUrl: String): String {
    val trimmed = baseUrl.trim()
    if (trimmed.isEmpty()) return ""
    val host =
        runCatching { java.net.URI(trimmed).host }
            .getOrNull()
            ?.lowercase()
            ?.takeIf { it.isNotBlank() }
            ?: return ""
    return when {
        host.contains("deepseek.com") -> "deepseek"
        host.contains("openai.com") -> "openai"
        host.contains("xiaomimimo.com") -> "xiaomi_mimo"
        host.contains("siliconflow.cn") || host.contains("siliconflow.com") -> "siliconflow"
        host.contains("dashscope.aliyuncs.com") -> "dashscope"
        host.contains("volces.com") -> "volcengine"
        host.contains("openrouter.ai") -> "openrouter"
        host.contains("generativelanguage.googleapis.com") -> "gemini"
        host.contains("minimaxi.com") || host.contains("minimax.io") -> "minimax"
        host.contains("bigmodel.cn") -> "zhipu"
        host.contains("moonshot.cn") || host.contains("moonshot.ai") -> "moonshot"
        host.contains("anthropic.com") -> "anthropic"
        else -> host
    }
}

internal fun resolveTtsUsageProviderId(region: String): String {
    val normalized = region.trim().lowercase()
    return when {
        normalized == "xiaomi_mimo" -> "xiaomi_mimo"
        normalized == "minimax" -> "minimax"
        normalized == "gemini" -> "gemini"
        normalized == "elevenlabs" -> "elevenlabs"
        normalized.startsWith("openai:") -> "openai_compatible"
        else -> "azure"
    }
}

internal fun isAzureTtsUsageRegion(region: String): Boolean {
    if (region.trim().isEmpty()) return false
    return resolveTtsUsageProviderId(region) == "azure"
}

internal fun summarizeAiUsage(
    snapshot: AiUsageSnapshot,
    range: AiUsageTimeRange,
    nowMillis: Long = System.currentTimeMillis(),
): AiUsageSummary {
    val todayKey = AiUsageStatsStore.formatDateKey(nowMillis)
    val monthPrefix = AiUsageStatsStore.formatMonthPrefix(nowMillis)
    val weekBounds = naturalWeekBounds(nowMillis)

    fun matchesRange(dateKey: String): Boolean =
        when (range) {
            AiUsageTimeRange.TODAY -> dateKey == todayKey
            AiUsageTimeRange.THIS_WEEK -> dateKey >= weekBounds.first && dateKey <= weekBounds.second
            AiUsageTimeRange.THIS_MONTH -> dateKey.startsWith(monthPrefix)
            AiUsageTimeRange.ALL_TIME -> true
        }

    val llmFiltered = snapshot.llmBuckets.filter { matchesRange(it.dateKey) }
    val ttsFiltered = snapshot.ttsBuckets.filter { matchesRange(it.dateKey) }
    val azureMonthlyCharsUsed =
        snapshot.ttsBuckets
            .filter { it.dateKey.startsWith(monthPrefix) && isAzureTtsUsageRegion(it.region) }
            .sumOf { it.synthesizedChars }

    val byFeature = aggregateByFeature(llmFiltered)
    val byModel = aggregateByModel(llmFiltered)
    val byProvider = aggregateByProvider(llmFiltered)
    val ttsByProvider = aggregateTtsByProvider(ttsFiltered)
    val ttsByModel = aggregateTtsByModel(ttsFiltered)

    val llmSeries =
        buildLlmPeriodSeries(
            buckets = llmFiltered,
            range = range,
            nowMillis = nowMillis,
            todayKey = todayKey,
        )
    val ttsSeries =
        buildTtsPeriodSeries(
            buckets = ttsFiltered,
            range = range,
            nowMillis = nowMillis,
            todayKey = todayKey,
        )

    return AiUsageSummary(
        range = range,
        llmRequestCount = llmFiltered.sumOf { it.requestCount },
        llmPromptTokens = llmFiltered.sumOf { it.promptTokens },
        llmCompletionTokens = llmFiltered.sumOf { it.completionTokens },
        llmEstimatedRequestCount = llmFiltered.sumOf { it.estimatedRequestCount },
        byFeature = byFeature,
        byModel = byModel,
        byProvider = byProvider,
        llmSeries = llmSeries,
        ttsRequestCount = ttsFiltered.sumOf { it.requestCount },
        ttsSynthesizedChars = ttsFiltered.sumOf { it.synthesizedChars },
        ttsCacheHitCount = ttsFiltered.sumOf { it.cacheHitCount },
        ttsCacheSavedChars = ttsFiltered.sumOf { it.cacheSavedChars },
        ttsByProvider = ttsByProvider,
        ttsByModel = ttsByModel,
        ttsSeries = ttsSeries,
        azureMonthlyCharsUsed = azureMonthlyCharsUsed,
    )
}

internal fun naturalWeekBounds(nowMillis: Long): Pair<String, String> {
    val mondayCal = mondayCalendarFor(nowMillis)
    val startKey = AiUsageStatsStore.formatDateKey(mondayCal.timeInMillis)
    val sundayCal = (mondayCal.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, 6) }
    val endKey = AiUsageStatsStore.formatDateKey(sundayCal.timeInMillis)
    return startKey to endKey
}

private fun mondayCalendarFor(nowMillis: Long): Calendar {
    val cal =
        Calendar.getInstance().apply {
            timeInMillis = nowMillis
            firstDayOfWeek = Calendar.MONDAY
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
    val diffToMonday = if (dayOfWeek == Calendar.SUNDAY) -6 else Calendar.MONDAY - dayOfWeek
    cal.add(Calendar.DAY_OF_MONTH, diffToMonday)
    return cal
}

private fun buildPeriodSlots(
    range: AiUsageTimeRange,
    nowMillis: Long,
    todayKey: String,
    existingDateKeys: List<String>,
): List<PeriodSlot> =
    when (range) {
        AiUsageTimeRange.TODAY ->
            listOf(
                PeriodSlot(
                    key = todayKey,
                    shortLabel = todayKey.takeLast(5),
                    fullLabel = todayKey,
                )
            )

        AiUsageTimeRange.THIS_WEEK -> {
            val cal = mondayCalendarFor(nowMillis)
            (0 until 7).map { offset ->
                val dayCal = (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, offset) }
                val key = AiUsageStatsStore.formatDateKey(dayCal.timeInMillis)
                PeriodSlot(
                    key = key,
                    shortLabel = WEEKDAY_SHORT_LABELS[offset],
                    fullLabel = "$key (${WEEKDAY_SHORT_LABELS[offset]})",
                    isFuture = key > todayKey,
                )
            }
        }

        AiUsageTimeRange.THIS_MONTH -> {
            val cal = Calendar.getInstance().apply { timeInMillis = nowMillis }
            val year = cal.get(Calendar.YEAR)
            val month = cal.get(Calendar.MONTH) + 1
            val daysInMonth = cal.getActualMaximum(Calendar.DAY_OF_MONTH)
            val todayDay = cal.get(Calendar.DAY_OF_MONTH)
            val displayDays = minOf(daysInMonth, maxOf(todayDay, 7))
            (1..displayDays).map { day ->
                val key = String.format(Locale.US, "%04d-%02d-%02d", year, month, day)
                PeriodSlot(
                    key = key,
                    shortLabel = "$day",
                    fullLabel = key,
                    isFuture = key > todayKey,
                )
            }
        }

        AiUsageTimeRange.ALL_TIME -> {
            val currentCal =
                Calendar.getInstance().apply {
                    timeInMillis = nowMillis
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
            val currentMonthKey = AiUsageStatsStore.formatMonthPrefix(currentCal.timeInMillis)
            val earliestAllowedCal =
                (currentCal.clone() as Calendar).apply { add(Calendar.MONTH, -23) }
            val earliestAllowedKey = AiUsageStatsStore.formatMonthPrefix(earliestAllowedCal.timeInMillis)
            val earliestDataMonth =
                existingDateKeys
                    .mapNotNull { key ->
                        if (key.length >= 7) {
                            val ym = key.substring(0, 7)
                            if (ym <= currentMonthKey) ym else null
                        } else {
                            null
                        }
                    }
                    .minOrNull()
            val sixMonthsAgoCal =
                (currentCal.clone() as Calendar).apply { add(Calendar.MONTH, -5) }
            val sixMonthsAgoKey = AiUsageStatsStore.formatMonthPrefix(sixMonthsAgoCal.timeInMillis)
            val rawStartMonthKey =
                if (earliestDataMonth != null && earliestDataMonth < sixMonthsAgoKey) {
                    earliestDataMonth
                } else {
                    sixMonthsAgoKey
                }
            val startMonthKey =
                if (rawStartMonthKey < earliestAllowedKey) earliestAllowedKey else rawStartMonthKey
            val startYear = startMonthKey.substring(0, 4).toIntOrNull() ?: currentCal.get(Calendar.YEAR)
            val startMonth =
                (startMonthKey.substring(5, 7).toIntOrNull() ?: (currentCal.get(Calendar.MONTH) + 1))
                    .coerceIn(1, 12)

            val cursor =
                Calendar.getInstance().apply {
                    set(Calendar.YEAR, startYear)
                    set(Calendar.MONTH, startMonth - 1)
                    set(Calendar.DAY_OF_MONTH, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
            val slots = mutableListOf<PeriodSlot>()
            var guard = 0
            while (guard < 24) {
                val monthKey = AiUsageStatsStore.formatMonthPrefix(cursor.timeInMillis)
                val m = cursor.get(Calendar.MONTH) + 1
                val y = cursor.get(Calendar.YEAR)
                slots.add(
                    PeriodSlot(
                        key = monthKey,
                        shortLabel = if (m == 1) "${y % 100}/1月" else "${m}月",
                        fullLabel = monthKey,
                        isFuture = false,
                    )
                )
                if (monthKey >= currentMonthKey) break
                cursor.add(Calendar.MONTH, 1)
                guard++
            }
            slots
        }
    }

private fun buildLlmPeriodSeries(
    buckets: List<LlmUsageBucket>,
    range: AiUsageTimeRange,
    nowMillis: Long,
    todayKey: String,
): List<LlmPeriodUsage> {
    val slots = buildPeriodSlots(range, nowMillis, todayKey, buckets.map { it.dateKey })
    val isMonthly = range == AiUsageTimeRange.ALL_TIME
    val grouped =
        buckets.groupBy { bucket ->
            if (isMonthly && bucket.dateKey.length >= 7) bucket.dateKey.substring(0, 7) else bucket.dateKey
        }
    return slots.map { slot ->
        val items = grouped[slot.key].orEmpty()
        val subDays =
            if (isMonthly && items.isNotEmpty()) {
                items
                    .groupBy { it.dateKey }
                    .map { (dateKey, dayItems) ->
                        LlmSubDayUsage(
                            dateKey = dateKey,
                            requestCount = dayItems.sumOf { it.requestCount },
                            promptTokens = dayItems.sumOf { it.promptTokens },
                            completionTokens = dayItems.sumOf { it.completionTokens },
                        )
                    }
                    .sortedByDescending { it.dateKey }
            } else {
                emptyList()
            }
        LlmPeriodUsage(
            key = slot.key,
            shortLabel = slot.shortLabel,
            fullLabel = slot.fullLabel,
            isFuture = slot.isFuture,
            requestCount = items.sumOf { it.requestCount },
            promptTokens = items.sumOf { it.promptTokens },
            completionTokens = items.sumOf { it.completionTokens },
            estimatedRequestCount = items.sumOf { it.estimatedRequestCount },
            byFeature = aggregateByFeature(items),
            byModel = aggregateByModel(items),
            byProvider = aggregateByProvider(items),
            subDays = subDays,
        )
    }
}

private fun buildTtsPeriodSeries(
    buckets: List<TtsUsageBucket>,
    range: AiUsageTimeRange,
    nowMillis: Long,
    todayKey: String,
): List<TtsPeriodUsage> {
    val slots = buildPeriodSlots(range, nowMillis, todayKey, buckets.map { it.dateKey })
    val isMonthly = range == AiUsageTimeRange.ALL_TIME
    val grouped =
        buckets.groupBy { bucket ->
            if (isMonthly && bucket.dateKey.length >= 7) bucket.dateKey.substring(0, 7) else bucket.dateKey
        }
    return slots.map { slot ->
        val items = grouped[slot.key].orEmpty()
        val subDays =
            if (isMonthly && items.isNotEmpty()) {
                items
                    .groupBy { it.dateKey }
                    .map { (dateKey, dayItems) ->
                        TtsSubDayUsage(
                            dateKey = dateKey,
                            requestCount = dayItems.sumOf { it.requestCount },
                            synthesizedChars = dayItems.sumOf { it.synthesizedChars },
                            cacheHitCount = dayItems.sumOf { it.cacheHitCount },
                            cacheSavedChars = dayItems.sumOf { it.cacheSavedChars },
                        )
                    }
                    .sortedByDescending { it.dateKey }
            } else {
                emptyList()
            }
        TtsPeriodUsage(
            key = slot.key,
            shortLabel = slot.shortLabel,
            fullLabel = slot.fullLabel,
            isFuture = slot.isFuture,
            requestCount = items.sumOf { it.requestCount },
            synthesizedChars = items.sumOf { it.synthesizedChars },
            cacheHitCount = items.sumOf { it.cacheHitCount },
            cacheSavedChars = items.sumOf { it.cacheSavedChars },
            byProvider = aggregateTtsByProvider(items),
            subDays = subDays,
        )
    }
}

private fun aggregateByFeature(items: List<LlmUsageBucket>): List<FeatureUsageBreakdown> =
    items
        .groupBy { it.feature }
        .map { (feature, list) ->
            FeatureUsageBreakdown(
                feature = feature,
                requestCount = list.sumOf { it.requestCount },
                promptTokens = list.sumOf { it.promptTokens },
                completionTokens = list.sumOf { it.completionTokens },
            )
        }
        .sortedByDescending { it.totalTokens }

private fun aggregateByModel(items: List<LlmUsageBucket>): List<ModelUsageBreakdown> =
    items
        .groupBy { it.model }
        .map { (model, list) ->
            ModelUsageBreakdown(
                model = model,
                requestCount = list.sumOf { it.requestCount },
                promptTokens = list.sumOf { it.promptTokens },
                completionTokens = list.sumOf { it.completionTokens },
            )
        }
        .sortedByDescending { it.totalTokens }

private fun aggregateByProvider(items: List<LlmUsageBucket>): List<ProviderUsageBreakdown> =
    items
        .groupBy { it.provider.trim().lowercase() }
        .map { (provider, list) ->
            ProviderUsageBreakdown(
                provider = provider,
                requestCount = list.sumOf { it.requestCount },
                promptTokens = list.sumOf { it.promptTokens },
                completionTokens = list.sumOf { it.completionTokens },
            )
        }
        .sortedByDescending { it.totalTokens }

private fun aggregateTtsByModel(items: List<TtsUsageBucket>): List<TtsModelUsageBreakdown> =
    items
        .groupBy { bucket ->
            bucket.model.trim().ifEmpty {
                if (isAzureTtsUsageRegion(bucket.region)) {
                    "Azure Neural"
                } else {
                    resolveTtsUsageProviderId(bucket.region)
                }
            }
        }
        .map { (model, list) ->
            TtsModelUsageBreakdown(
                model = model,
                requestCount = list.sumOf { it.requestCount },
                synthesizedChars = list.sumOf { it.synthesizedChars },
                cacheHitCount = list.sumOf { it.cacheHitCount },
                cacheSavedChars = list.sumOf { it.cacheSavedChars },
            )
        }
        .sortedWith(
            compareByDescending<TtsModelUsageBreakdown> { it.synthesizedChars }
                .thenByDescending { it.cacheSavedChars }
        )

private fun aggregateTtsByProvider(items: List<TtsUsageBucket>): List<TtsProviderUsageBreakdown> =
    items
        .groupBy { resolveTtsUsageProviderId(it.region) }
        .map { (providerId, list) ->
            TtsProviderUsageBreakdown(
                providerId = providerId,
                requestCount = list.sumOf { it.requestCount },
                synthesizedChars = list.sumOf { it.synthesizedChars },
                cacheHitCount = list.sumOf { it.cacheHitCount },
                cacheSavedChars = list.sumOf { it.cacheSavedChars },
            )
        }
        .sortedWith(
            compareByDescending<TtsProviderUsageBreakdown> { it.synthesizedChars }
                .thenByDescending { it.cacheSavedChars }
        )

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
