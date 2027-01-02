package me.ash.reader.domain.service

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ash.reader.R
import me.ash.reader.domain.data.Diff
import me.ash.reader.domain.data.DiffMapHolder
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.model.ai.DailyBriefRecord
import me.ash.reader.domain.model.ai.DailyBriefSourceArticle
import me.ash.reader.domain.model.article.ArticleDateBucketRow
import me.ash.reader.domain.model.article.ArticleDateJumpItem
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.general.Filter
import me.ash.reader.domain.model.group.GroupWithFeed
import me.ash.reader.domain.repository.AiChatReplyResult
import me.ash.reader.domain.repository.AiChatRepository
import me.ash.reader.domain.repository.AiChatStreamProgress
import me.ash.reader.infrastructure.net.openai.supportsThinkingToggle
import me.ash.reader.domain.repository.AiDailyBriefRepository
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.repository.buildDailyBriefCacheKey
import me.ash.reader.domain.repository.buildDailyBriefCacheScopePrefix
import me.ash.reader.domain.repository.buildDailyBriefTtsHtml
import me.ash.reader.domain.repository.convertDailyBriefRecordForDisplay
import me.ash.reader.domain.repository.extractCachedDailyBriefDayKeysForScope
import me.ash.reader.domain.repository.formatDailyBriefDayKey
import me.ash.reader.domain.repository.formatDailyBriefTtsDateLabel
import me.ash.reader.domain.repository.parseDailyBriefCacheKey
import me.ash.reader.domain.repository.resolveDailyBriefMaxTotalChars
import me.ash.reader.domain.repository.selectDailyBriefCandidates
import me.ash.reader.infrastructure.android.DailyBriefCacheStore
import me.ash.reader.infrastructure.android.DailyBriefChatStore
import me.ash.reader.infrastructure.android.htmlSegmentCharCounts
import me.ash.reader.infrastructure.android.ttsqueue.DAILY_BRIEF_TTS_ID_PREFIX
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueMode
import me.ash.reader.infrastructure.android.ttsqueue.charsToMs
import me.ash.reader.infrastructure.android.ttsqueue.isSyntheticDailyBriefArticleId
import me.ash.reader.infrastructure.di.ApplicationScope
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.html.TraditionalChineseConverter
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.DailyBriefSourceFilter
import me.ash.reader.infrastructure.preference.ResolvedDailyBriefFeedFilter
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.preference.dailyBriefSourceFilterForAccount
import me.ash.reader.infrastructure.preference.formatDailyBriefSourceFilterBadgeText
import me.ash.reader.infrastructure.preference.resolveAiConfig
import me.ash.reader.infrastructure.preference.resolveEffectiveDailyBriefFeedFilter
import me.ash.reader.ui.page.home.brief.DAILY_BRIEF_CHAT_MAX_FOCUS_SOURCES
import me.ash.reader.ui.page.home.brief.DAILY_BRIEF_CHAT_MAX_SOURCE_SNIPPET_CHARS
import me.ash.reader.ui.page.home.brief.DailyBriefChatFocus
import me.ash.reader.ui.page.home.brief.buildDailyBriefChatContext
import me.ash.reader.ui.page.home.reading.AI_CHAT_ROLE_ASSISTANT
import me.ash.reader.ui.page.home.reading.AI_CHAT_ROLE_USER
import me.ash.reader.ui.page.home.reading.extractAiSummaryPlainText
import me.ash.reader.ui.page.home.reading.resolveAiChatPrompt
import timber.log.Timber

data class DailyBriefScope(
    val groupId: String? = null,
    val feedId: String? = null,
    val filterIndex: Int,
    val searchContent: String? = null,
    val sortAscending: Boolean = false,
    val scopeLabel: String,
) {
    val isGlobalScope: Boolean
        get() = groupId == null && feedId == null && searchContent.isNullOrBlank()
}

data class DailyBriefDetailTarget(
    val dateMillis: Long,
    val groupId: String?,
    val feedId: String?,
    val filterIndex: Int,
    val searchContent: String?,
    val scopeLabel: String,
)

sealed interface DailyBriefGenerateResult {
    data class Success(
        val record: DailyBriefRecord,
        val fromCache: Boolean = false,
    ) : DailyBriefGenerateResult
    data object Empty : DailyBriefGenerateResult
    data object NotConfigured : DailyBriefGenerateResult
    data class Error(val message: String) : DailyBriefGenerateResult
}

sealed interface DailyBriefTaskState {
    data class Generating(val candidateCount: Int = 0) : DailyBriefTaskState
    data class Failed(val message: String) : DailyBriefTaskState
}

internal fun filterUnreadArticlesWithDiffMap(
    articles: List<ArticleWithFeed>,
    diffs: Map<String, Diff>,
): List<ArticleWithFeed> =
    articles.filter { articleWithFeed ->
        diffs[articleWithFeed.article.id]?.isUnread ?: articleWithFeed.article.isUnread
    }

internal fun applyDiffMapToUnreadCountsByDay(
    baseCountsByDay: Map<String, Int>,
    diffArticles: List<ArticleWithFeed>,
    diffs: Map<String, Diff>,
): Map<String, Int> {
    if (diffs.isEmpty() || diffArticles.isEmpty()) return baseCountsByDay
    val adjusted = baseCountsByDay.toMutableMap()
    diffArticles.forEach { articleWithFeed ->
        val diff = diffs[articleWithFeed.article.id] ?: return@forEach
        val dbUnread = articleWithFeed.article.isUnread
        if (dbUnread == diff.isUnread) return@forEach
        val dayKey = formatDailyBriefDayKey(articleWithFeed.article.date)
        val current = adjusted[dayKey] ?: 0
        adjusted[dayKey] =
            if (dbUnread && !diff.isUnread) {
                (current - 1).coerceAtLeast(0)
            } else {
                current + 1
            }
    }
    return adjusted
}

internal fun extractGeneratingDailyBriefCountsByDayKey(
    taskStates: Map<String, DailyBriefTaskState>,
    scopePrefix: String,
): Map<String, Int> =
    buildMap {
        taskStates.forEach { (cacheKey, state) ->
            if (state is DailyBriefTaskState.Generating && cacheKey.startsWith(scopePrefix)) {
                val dayKey = cacheKey.removePrefix(scopePrefix)
                if (dayKey.isNotBlank()) {
                    put(dayKey, state.candidateCount)
                }
            }
        }
    }

data class DailyBriefCompletionEvent(
    val cacheKey: String,
    val dayKey: String,
    val dateLabel: String,
    val scopeLabel: String,
    val success: Boolean,
    val errorMessage: String? = null,
)

enum class TtsDailyBriefScopeFilter {
    All,
    Unread,
}

data class TtsDailyBriefLoadResult(
    val loadedCount: Int,
    val generatedToday: Boolean = false,
    val errorMessage: String? = null,
)

fun formatDailyBriefTtsTitle(
    dateMillis: Long,
    headline: String,
    scopeLabel: String,
    locale: Locale = Locale.getDefault(),
): String {
    val isChinese = locale.language.startsWith("zh", ignoreCase = true)
    val pattern = if (isChinese) "M月d日" else "MMM d"
    val shortDate = SimpleDateFormat(pattern, locale).format(Date(dateMillis))
    val tail = headline.replace(Regex("\\s+"), " ").trim().ifBlank { scopeLabel.trim() }
    return if (tail.isBlank()) shortDate else "$shortDate · $tail"
}

internal fun selectPastBriefBackfillTargets(
    availableDates: List<ArticleDateJumpItem>,
    cachedDayKeys: Set<String>,
    todayDate: Date,
    maxDays: Int,
): List<ArticleDateJumpItem> {
    if (maxDays <= 0 || availableDates.isEmpty()) return emptyList()
    val todayDayKey = formatDailyBriefDayKey(todayDate)
    val earliestDayKey =
        formatDailyBriefDayKey(
            Calendar.getInstance()
                .apply {
                    time = todayDate
                    add(Calendar.DAY_OF_MONTH, -maxDays)
                }
                .time
        )
    return availableDates
        .distinctBy { formatDailyBriefDayKey(it.date) }
        .filter { item ->
            val dayKey = formatDailyBriefDayKey(item.date)
            item.articleCount > 0 &&
                dayKey >= earliestDayKey &&
                dayKey < todayDayKey &&
                dayKey !in cachedDayKeys
        }
        .sortedByDescending { formatDailyBriefDayKey(it.date) }
        .take(maxDays)
}

@Singleton
class DailyBriefService
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val rssService: RssService,
    private val accountService: AccountService,
    private val articleDao: ArticleDao,
    private val groupDao: GroupDao,
    private val settingsProvider: SettingsProvider,
    private val aiDailyBriefRepository: AiDailyBriefRepository,
    private val aiChatRepository: AiChatRepository,
    private val dailyBriefCacheStore: DailyBriefCacheStore,
    private val dailyBriefChatStore: DailyBriefChatStore,
    private val ttsQueueController: TtsQueueController,
    private val diffMapHolder: DiffMapHolder,
    @ApplicationScope private val applicationScope: CoroutineScope,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val _taskStates = MutableStateFlow<Map<String, DailyBriefTaskState>>(emptyMap())
    val taskStates: StateFlow<Map<String, DailyBriefTaskState>> = _taskStates.asStateFlow()

    val cacheVersion: StateFlow<Long> = dailyBriefCacheStore.cacheVersion

    val sourceFilterFlow: Flow<DailyBriefSourceFilter> =
        combine(
            settingsProvider.settingsFlow,
            accountService.currentAccountFlow,
        ) { settings, account ->
            settings.dailyBriefSourceFilterForAccount(account?.id)
        }.distinctUntilChanged()

    val retentionConfigFlow: Flow<Pair<Int, Int>> =
        settingsProvider.settingsFlow
            .map {
                it.dailyBriefGlobalRetention.days to it.dailyBriefUnreadRetention.days
            }
            .distinctUntilChanged()

    val diffMapSnapshotFlow = diffMapHolder.diffMapSnapshotFlow

    private val _completionEvents =
        MutableSharedFlow<DailyBriefCompletionEvent>(extraBufferCapacity = 16)
    val completionEvents: SharedFlow<DailyBriefCompletionEvent> = _completionEvents.asSharedFlow()

    private class ActiveGeneration(
        val deferred: Deferred<DailyBriefGenerateResult>,
        val forceRegenerate: Boolean,
        val emitCompletionEvent: AtomicBoolean,
    )

    private val activeJobsLock = Any()
    private val activeGenerations = HashMap<String, ActiveGeneration>()

    init {
        applicationScope.launch(ioDispatcher) {
            ttsQueueController.completedArticleIds.collect { completedId ->
                if (isSyntheticDailyBriefArticleId(completedId)) {
                    val cacheKey = completedId.removePrefix(DAILY_BRIEF_TTS_ID_PREFIX)
                    try {
                        setBriefReadState(cacheKey = cacheKey, isRead = true)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to update brief read state after TTS completion")
                    }
                }
            }
        }
    }

    suspend fun setBriefReadState(cacheKey: String, isRead: Boolean) {
        dailyBriefCacheStore.updateReadState(cacheKey = cacheKey, isRead = isRead)
    }

    suspend fun queryUnreadSourceArticleIds(articleIds: List<String>): Set<String> {
        val uniqueIds = articleIds.distinct()
        if (uniqueIds.isEmpty()) return emptySet()
        val accountId = accountService.getCurrentAccountId()
        val unread = hashSetOf<String>()
        uniqueIds.chunked(500).forEach { chunk ->
            unread += articleDao.queryUnreadArticleIds(accountId = accountId, ids = chunk)
        }
        val diffs = diffMapHolder.diffMap.toMap()
        uniqueIds.forEach { id ->
            val diff = diffs[id] ?: return@forEach
            if (diff.isUnread) {
                unread += id
            } else {
                unread -= id
            }
        }
        return unread
    }

    suspend fun markSourceArticlesAsRead(articleIds: List<String>): Int {
        val unreadIds = queryUnreadSourceArticleIds(articleIds)
        if (unreadIds.isEmpty()) return 0
        val accountId = accountService.getCurrentAccountId()
        val targets =
            unreadIds.chunked(500).flatMap { chunk ->
                articleDao.queryArticleWithFeedByIds(accountId = accountId, ids = chunk)
            }
        if (targets.isEmpty()) return 0
        diffMapHolder.updateDiff(articleWithFeed = targets.toTypedArray(), isUnread = false)
        diffMapHolder.commitDiffsToDbAndAwait()
        return targets.size
    }

    suspend fun buildScopePrefix(scope: DailyBriefScope): String =
        buildDailyBriefCacheScopePrefix(
            accountId = accountService.getCurrentAccountId(),
            groupId = scope.groupId,
            feedId = scope.feedId,
            filterIndex = scope.filterIndex,
            searchContent = scope.searchContent,
        )

    suspend fun buildCacheKey(date: Date, scope: DailyBriefScope): String =
        buildDailyBriefCacheKey(
            accountId = accountService.getCurrentAccountId(),
            groupId = scope.groupId,
            feedId = scope.feedId,
            filterIndex = scope.filterIndex,
            searchContent = scope.searchContent,
            dayKey = formatDailyBriefDayKey(date),
        )

    fun startGeneration(
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        forceRegenerate: Boolean = false,
    ) {
        applicationScope.launch(ioDispatcher) {
            runCoordinatedGeneration(
                date = date,
                dateLabel = dateLabel,
                scope = scope,
                forceRegenerate = forceRegenerate,
                emitCompletionEvent = true,
            )
        }
    }

    private suspend fun runCoordinatedGeneration(
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        forceRegenerate: Boolean,
        emitCompletionEvent: Boolean,
        explicitAccountId: Int? = null,
    ): DailyBriefGenerateResult {
        val accountId = explicitAccountId ?: accountService.getCurrentAccountId()
        val dayKey = formatDailyBriefDayKey(date)
        val cacheKey =
            buildDailyBriefCacheKey(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
                dayKey = dayKey,
            )
        var replacedDeferred: Deferred<DailyBriefGenerateResult>? = null
        val existingToAwait: Deferred<DailyBriefGenerateResult>? =
            synchronized(activeJobsLock) {
                val existing = activeGenerations[cacheKey]?.takeIf { it.deferred.isActive }
                if (existing != null) {
                    if (emitCompletionEvent) {
                        existing.emitCompletionEvent.set(true)
                    }
                    if (forceRegenerate && !existing.forceRegenerate) {
                        replacedDeferred = existing.deferred
                        null
                    } else {
                        existing.deferred
                    }
                } else {
                    null
                }
            }
        if (existingToAwait != null) {
            return existingToAwait.await()
        }
        replacedDeferred?.cancel()

        val emitFlag = AtomicBoolean(emitCompletionEvent)
        val created =
            synchronized(activeJobsLock) {
                val existing = activeGenerations[cacheKey]?.takeIf { it.deferred.isActive }
                if (existing != null && !(forceRegenerate && !existing.forceRegenerate)) {
                    if (emitCompletionEvent) {
                        existing.emitCompletionEvent.set(true)
                    }
                    existing
                } else {
                    val previousToCancel = existing?.deferred
                    lateinit var entry: ActiveGeneration
                    val deferred =
                        applicationScope.async(ioDispatcher) {
                            executeGeneration(
                                accountId = accountId,
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                date = date,
                                dateLabel = dateLabel,
                                scope = scope,
                                forceRegenerate = forceRegenerate,
                                emitCompletionEventFlag = emitFlag,
                                isCurrentActive = {
                                    synchronized(activeJobsLock) {
                                        activeGenerations[cacheKey] === entry
                                    }
                                },
                            )
                        }
                    entry =
                        ActiveGeneration(
                            deferred = deferred,
                            forceRegenerate = forceRegenerate,
                            emitCompletionEvent = emitFlag,
                        )
                    activeGenerations[cacheKey] = entry
                    deferred.invokeOnCompletion {
                        synchronized(activeJobsLock) {
                            if (activeGenerations[cacheKey] === entry) {
                                activeGenerations.remove(cacheKey)
                            }
                        }
                    }
                    previousToCancel?.cancel()
                    entry
                }
            }
        return created.deferred.await()
    }

    private suspend fun executeGeneration(
        accountId: Int,
        cacheKey: String,
        dayKey: String,
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        forceRegenerate: Boolean,
        emitCompletionEventFlag: AtomicBoolean,
        isCurrentActive: () -> Boolean,
    ): DailyBriefGenerateResult {
        try {
            pruneIfNeeded()
            val (effectiveFilter, groupsWithFeeds) =
                resolveEffectiveSourceFilterWithSources(scope = scope, accountId = accountId)
            if (!forceRegenerate) {
                val cached = dailyBriefCacheStore.get(cacheKey)
                val filterMatches =
                    !scope.isGlobalScope ||
                        cached?.sourceFilterSignature == effectiveFilter.signature()
                if (cached != null && filterMatches) {
                    _taskStates.update { it - cacheKey }
                    return DailyBriefGenerateResult.Success(cached, fromCache = true)
                }
            }

            _taskStates.update { it + (cacheKey to DailyBriefTaskState.Generating(0)) }
            val articles =
                queryArticlesForDate(
                    date = date,
                    scope = scope,
                    resolvedFilterAndSources = effectiveFilter to groupsWithFeeds,
                    explicitAccountId = accountId,
                )
            val result =
                generateAndCache(
                    date = date,
                    dateLabel = dateLabel,
                    scope = scope,
                    articles = articles,
                    resolvedEffectiveFilter = effectiveFilter,
                    explicitAccountId = accountId,
                    explicitCacheKey = cacheKey,
                    onCandidatesReady = { count ->
                        _taskStates.update {
                            it + (cacheKey to DailyBriefTaskState.Generating(count))
                        }
                    },
                )
            when (result) {
                is DailyBriefGenerateResult.Success -> {
                    _taskStates.update { it - cacheKey }
                    if (emitCompletionEventFlag.get()) {
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = true,
                            )
                        )
                    }
                }
                DailyBriefGenerateResult.Empty -> {
                    val msg = context.getString(R.string.daily_brief_error_empty)
                    _taskStates.update { it + (cacheKey to DailyBriefTaskState.Failed(msg)) }
                    if (emitCompletionEventFlag.get()) {
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = false,
                                errorMessage = msg,
                            )
                        )
                    }
                }
                DailyBriefGenerateResult.NotConfigured -> {
                    val msg = context.getString(R.string.daily_brief_error_not_configured)
                    _taskStates.update { it + (cacheKey to DailyBriefTaskState.Failed(msg)) }
                    if (emitCompletionEventFlag.get()) {
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = false,
                                errorMessage = msg,
                            )
                        )
                    }
                }
                is DailyBriefGenerateResult.Error -> {
                    _taskStates.update {
                        it + (cacheKey to DailyBriefTaskState.Failed(result.message))
                    }
                    if (emitCompletionEventFlag.get()) {
                        _completionEvents.tryEmit(
                            DailyBriefCompletionEvent(
                                cacheKey = cacheKey,
                                dayKey = dayKey,
                                dateLabel = dateLabel,
                                scopeLabel = scope.scopeLabel,
                                success = false,
                                errorMessage = result.message,
                            )
                        )
                    }
                }
            }
            return result
        } catch (ce: CancellationException) {
            if (isCurrentActive()) {
                _taskStates.update { current ->
                    if (current[cacheKey] is DailyBriefTaskState.Generating) current - cacheKey else current
                }
            }
            throw ce
        } catch (t: Throwable) {
            val msg = t.message?.takeIf { it.isNotBlank() }
                ?: context.getString(R.string.daily_brief_error_unknown)
            if (isCurrentActive()) {
                _taskStates.update { it + (cacheKey to DailyBriefTaskState.Failed(msg)) }
            }
            if (emitCompletionEventFlag.get()) {
                _completionEvents.tryEmit(
                    DailyBriefCompletionEvent(
                        cacheKey = cacheKey,
                        dayKey = dayKey,
                        dateLabel = dateLabel,
                        scopeLabel = scope.scopeLabel,
                        success = false,
                        errorMessage = msg,
                    )
                )
            }
            return DailyBriefGenerateResult.Error(msg)
        } finally {
            if (isCurrentActive()) {
                _taskStates.update { current ->
                    if (current[cacheKey] is DailyBriefTaskState.Generating) current - cacheKey else current
                }
            }
        }
    }

    suspend fun backfillRecentPastGlobalBriefs(
        accountId: Int,
        scopeLabel: String,
        dateLabelFormatter: (Date) -> String,
    ): Int {
        val settings = settingsProvider.settings
        if (!settings.dailyBriefAutoBackfill.value) return 0
        if (!settings.resolveAiConfig(AiFeatureScene.DAILY_BRIEF).isConfigured) return 0
        if (accountId != accountService.getCurrentAccountId()) return 0

        val scope =
            DailyBriefScope(
                groupId = null,
                feedId = null,
                filterIndex = Filter.All.index,
                searchContent = null,
                sortAscending = false,
                scopeLabel = scopeLabel,
            )
        val availableDates = queryAvailableDates(scope = scope, explicitAccountId = accountId)
        val cachedDayKeys = queryCachedDayKeys(scope = scope, explicitAccountId = accountId)
        val targets =
            selectPastBriefBackfillTargets(
                availableDates = availableDates,
                cachedDayKeys = cachedDayKeys,
                todayDate = Date(),
                maxDays = settings.dailyBriefAutoBackfillDays.days,
            )
        if (targets.isEmpty()) return 0

        var generatedCount = 0
        for (item in targets) {
            if (accountId != accountService.getCurrentAccountId()) break
            if (!settingsProvider.settings.dailyBriefAutoBackfill.value) break
            when (
                val result =
                    runCoordinatedGeneration(
                        date = item.date,
                        dateLabel = dateLabelFormatter(item.date),
                        scope = scope,
                        forceRegenerate = false,
                        emitCompletionEvent = false,
                        explicitAccountId = accountId,
                    )
            ) {
                is DailyBriefGenerateResult.Success -> {
                    if (!result.fromCache) {
                        generatedCount += 1
                    }
                }
                is DailyBriefGenerateResult.Error,
                DailyBriefGenerateResult.NotConfigured -> break
                DailyBriefGenerateResult.Empty -> continue
            }
        }
        return generatedCount
    }

    suspend fun queryAccountSources(): Pair<Int, List<GroupWithFeed>> {
        val accountId = accountService.getCurrentAccountId()
        val groupsWithFeeds = rssService.get().queryAllGroupWithFeeds()
        return accountId to groupsWithFeeds
    }

    suspend fun queryAccountGroupWithFeeds(): List<GroupWithFeed> =
        rssService.get().queryAllGroupWithFeeds()

    suspend fun queryCurrentEffectiveSourceFilter(): DailyBriefSourceFilter {
        val (accountId, groupsWithFeeds) = queryAccountSources()
        val raw = settingsProvider.settings.dailyBriefSourceFilterForAccount(accountId)
        if (!raw.isActive) return DailyBriefSourceFilter()
        val accountGroupIds = groupsWithFeeds.mapTo(hashSetOf()) { it.group.id }
        val accountFeedIds =
            groupsWithFeeds.flatMapTo(hashSetOf()) { gwf -> gwf.feeds.map { it.id } }
        return raw.scopedToAccount(
            accountGroupIds = accountGroupIds,
            accountFeedIds = accountFeedIds,
        )
    }

    private suspend fun resolveEffectiveSourceFilterWithSources(
        scope: DailyBriefScope,
        accountId: Int,
    ): Pair<DailyBriefSourceFilter, List<GroupWithFeed>> {
        if (!scope.isGlobalScope) return DailyBriefSourceFilter() to emptyList()
        val raw = settingsProvider.settings.dailyBriefSourceFilterForAccount(accountId)
        if (!raw.isActive) return DailyBriefSourceFilter() to emptyList()
        val groupsWithFeeds = groupDao.queryAllGroupWithFeed(accountId)
        val accountGroupIds = groupsWithFeeds.mapTo(hashSetOf()) { it.group.id }
        val accountFeedIds =
            groupsWithFeeds.flatMapTo(hashSetOf()) { gwf -> gwf.feeds.map { it.id } }
        return raw.scopedToAccount(
            accountGroupIds = accountGroupIds,
            accountFeedIds = accountFeedIds,
        ) to groupsWithFeeds
    }

    suspend fun resolveEffectiveSourceFilter(
        scope: DailyBriefScope,
        explicitAccountId: Int? = null,
    ): DailyBriefSourceFilter {
        val accountId = explicitAccountId ?: accountService.getCurrentAccountId()
        return resolveEffectiveSourceFilterWithSources(scope = scope, accountId = accountId).first
    }

    suspend fun queryAvailableDates(
        scope: DailyBriefScope,
        explicitAccountId: Int? = null,
    ): List<ArticleDateJumpItem> {
        val accountId = explicitAccountId ?: accountService.getCurrentAccountId()
        val (effectiveFilter, groupsWithFeeds) =
            resolveEffectiveSourceFilterWithSources(scope = scope, accountId = accountId)
        val trimmedSearch = scope.searchContent?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedFeedFilter =
            resolveEffectiveDailyBriefFeedFilter(
                filter = effectiveFilter,
                groupsWithFeeds = groupsWithFeeds,
            )
        if (resolvedFeedFilter is ResolvedDailyBriefFeedFilter.All) {
            val rows =
                articleDao.queryArticleDateBuckets(
                    accountId = accountId,
                    groupId = scope.groupId,
                    feedId = scope.feedId,
                    filterIndex = scope.filterIndex,
                    searchContent = trimmedSearch,
                    sortAscending = scope.sortAscending,
                )
            var articleOffset = 0
            return rows.map { row ->
                ArticleDateJumpItem(
                    date = row.date,
                    articleCount = row.articleCount,
                    articleOffset = articleOffset,
                ).also {
                    articleOffset += row.articleCount
                }
            }
        }
        if (resolvedFeedFilter is ResolvedDailyBriefFeedFilter.Empty) {
            return emptyList()
        }
        val rows: List<ArticleDateBucketRow> =
            when (resolvedFeedFilter) {
                is ResolvedDailyBriefFeedFilter.IncludeFeeds ->
                    queryIncludedFeedDateBuckets(
                        accountId = accountId,
                        scope = scope,
                        trimmedSearch = trimmedSearch,
                        includedFeedIds = resolvedFeedFilter.feedIds,
                    )
                is ResolvedDailyBriefFeedFilter.ExcludeFeeds ->
                    if (resolvedFeedFilter.feedIds.size <= SQL_FEED_CHUNK_SIZE) {
                        articleDao.queryArticleDateBucketsByExcludedFeeds(
                            accountId = accountId,
                            groupId = scope.groupId,
                            feedId = scope.feedId,
                            filterIndex = scope.filterIndex,
                            searchContent = trimmedSearch,
                            excludedFeedIds = resolvedFeedFilter.feedIds,
                            sortAscending = scope.sortAscending,
                        )
                    } else {
                        val excludedSet = resolvedFeedFilter.feedIds.toHashSet()
                        val includedFeedIds =
                            groupsWithFeeds
                                .flatMap { gwf -> gwf.feeds.map { it.id } }
                                .filterNot { it in excludedSet }
                                .distinct()
                        queryIncludedFeedDateBuckets(
                            accountId = accountId,
                            scope = scope,
                            trimmedSearch = trimmedSearch,
                            includedFeedIds = includedFeedIds,
                        )
                    }
                ResolvedDailyBriefFeedFilter.All,
                ResolvedDailyBriefFeedFilter.Empty -> emptyList()
            }
        var articleOffset = 0
        return rows.map { row ->
            ArticleDateJumpItem(
                date = row.date,
                articleCount = row.articleCount,
                articleOffset = articleOffset,
            ).also {
                articleOffset += row.articleCount
            }
        }
    }

    private suspend fun queryIncludedFeedDateBuckets(
        accountId: Int,
        scope: DailyBriefScope,
        trimmedSearch: String?,
        includedFeedIds: List<String>,
    ): List<ArticleDateBucketRow> {
        if (includedFeedIds.isEmpty()) return emptyList()
        if (includedFeedIds.size <= SQL_FEED_CHUNK_SIZE) {
            return articleDao.queryArticleDateBucketsByIncludedFeeds(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = trimmedSearch,
                includedFeedIds = includedFeedIds,
                sortAscending = scope.sortAscending,
            )
        }
        val mergedByDay = linkedMapOf<String, Pair<Date, Int>>()
        includedFeedIds.chunked(SQL_FEED_CHUNK_SIZE).forEach { chunk ->
            val chunkRows =
                articleDao.queryArticleDateBucketsByIncludedFeeds(
                    accountId = accountId,
                    groupId = scope.groupId,
                    feedId = scope.feedId,
                    filterIndex = scope.filterIndex,
                    searchContent = trimmedSearch,
                    includedFeedIds = chunk,
                    sortAscending = scope.sortAscending,
                )
            chunkRows.forEach { row ->
                val dayKey = formatDailyBriefDayKey(row.date)
                val existing = mergedByDay[dayKey]
                if (existing == null) {
                    mergedByDay[dayKey] = row.date to row.articleCount
                } else {
                    val earlierDate =
                        if (row.date.before(existing.first)) row.date else existing.first
                    mergedByDay[dayKey] = earlierDate to (existing.second + row.articleCount)
                }
            }
        }
        val merged =
            mergedByDay.values.map { (date, count) ->
                ArticleDateBucketRow(date = date, articleCount = count)
            }
        return if (scope.sortAscending) {
            merged.sortedBy { it.date.time }
        } else {
            merged.sortedByDescending { it.date.time }
        }
    }

    private suspend fun pruneIfNeeded() {
        try {
            val removedKeys =
                dailyBriefCacheStore.pruneExpiredReturningRemovedKeys(
                    globalRetentionDays = settingsProvider.settings.dailyBriefGlobalRetention.days,
                    unreadRetentionDays = settingsProvider.settings.dailyBriefUnreadRetention.days,
                )
            if (removedKeys.isNotEmpty()) {
                dailyBriefChatStore.removeSessions(removedKeys)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            Timber.w(e, "Failed to prune daily brief cache")
        }
    }

    suspend fun cachedBriefCount(): Int {
        pruneIfNeeded()
        return dailyBriefCacheStore.count()
    }

    suspend fun clearAllBriefCache(): Int {
        val removed = dailyBriefCacheStore.clearAll()
        dailyBriefChatStore.clearAll()
        return removed
    }

    suspend fun getBriefChatMessages(cacheKey: String): List<AiChatMessage> =
        dailyBriefChatStore.getMessages(cacheKey)

    suspend fun clearBriefChatMessages(cacheKey: String) {
        dailyBriefChatStore.clearMessages(cacheKey)
    }

    suspend fun appendBriefChatUserMessage(
        cacheKey: String,
        question: String,
        contextType: String = "manual",
    ): AiChatMessage =
        dailyBriefChatStore.appendMessage(
            cacheKey = cacheKey,
            role = AI_CHAT_ROLE_USER,
            content = question,
            contextType = contextType,
        )

    suspend fun appendBriefChatAssistantMessage(
        cacheKey: String,
        content: String,
        contextType: String = "manual",
    ): AiChatMessage =
        dailyBriefChatStore.appendMessage(
            cacheKey = cacheKey,
            role = AI_CHAT_ROLE_ASSISTANT,
            content = content,
            contextType = contextType,
        )

    fun isBriefChatConfigured(): Boolean =
        settingsProvider.settings.resolveAiConfig(AiFeatureScene.CHAT).isConfigured

    fun currentBriefChatConfigSummary(): Pair<String, Boolean> {
        val chatConfig = settingsProvider.settings.resolveAiConfig(AiFeatureScene.CHAT)
        return chatConfig.effectiveModel to supportsThinkingToggle(chatConfig.baseUrl)
    }

    fun briefChatNotConfiguredErrorMessage(): String =
        context.getString(R.string.daily_brief_error_not_configured)

    suspend fun requestBriefChatReply(
        record: DailyBriefRecord,
        dateLabel: String,
        focus: DailyBriefChatFocus?,
        historyBeforeQuestion: List<AiChatMessage>,
        userQuestion: String,
        contextType: String = "manual",
        webSearchEnabled: Boolean = true,
        thinkingEnabled: Boolean = false,
    ): ApiResult<AiChatMessage> =
        when (
            val result =
                requestBriefChatReplyStreaming(
                    record = record,
                    dateLabel = dateLabel,
                    focus = focus,
                    historyBeforeQuestion = historyBeforeQuestion,
                    userQuestion = userQuestion,
                    contextType = contextType,
                    webSearchEnabled = webSearchEnabled,
                    thinkingEnabled = thinkingEnabled,
                )
        ) {
            is ApiResult.Success -> ApiResult.Success(result.data.first)
            is ApiResult.BizError -> ApiResult.BizError(result.exception)
            is ApiResult.NetworkError -> ApiResult.NetworkError(result.exception)
            is ApiResult.UnknownError -> ApiResult.UnknownError(result.throwable)
        }

    suspend fun requestBriefChatReplyStreaming(
        record: DailyBriefRecord,
        dateLabel: String,
        focus: DailyBriefChatFocus?,
        historyBeforeQuestion: List<AiChatMessage>,
        userQuestion: String,
        contextType: String = "manual",
        webSearchEnabled: Boolean = true,
        thinkingEnabled: Boolean = false,
        onProgress: (AiChatStreamProgress) -> Unit = {},
    ): ApiResult<Pair<AiChatMessage, AiChatReplyResult>> {
        val settings = settingsProvider.settings
        val chatConfig = settings.resolveAiConfig(AiFeatureScene.CHAT)
        if (!chatConfig.isConfigured) {
            return ApiResult.BizError(Exception(briefChatNotConfiguredErrorMessage()))
        }

        val articleSnippetsById =
            if (focus == null) {
                emptyMap()
            } else {
                val targetIds =
                    focus.topic.articleIds
                        .distinct()
                        .take(DAILY_BRIEF_CHAT_MAX_FOCUS_SOURCES)
                buildMap {
                    targetIds.forEach { id ->
                        val article = articleDao.queryById(id)?.article ?: return@forEach
                        val raw =
                            article.aiSummary?.takeIf { it.isNotBlank() }
                                ?: article.shortDescription.takeIf { it.isNotBlank() }
                                ?: article.rawDescription
                        val plain =
                            extractAiSummaryPlainText(raw)
                                .trim()
                                .take(DAILY_BRIEF_CHAT_MAX_SOURCE_SNIPPET_CHARS)
                        if (plain.isNotBlank()) {
                            put(id, plain)
                        }
                    }
                }
            }

        val (briefContext, focusSnippet) =
            buildDailyBriefChatContext(
                record = record,
                dateLabel = dateLabel,
                focus = focus,
                articleSnippetsById = articleSnippetsById,
            )

        return when (
            val result =
                aiChatRepository.requestReplyStreaming(
                    baseUrl = chatConfig.baseUrl,
                    apiKey = chatConfig.apiKey,
                    model = chatConfig.effectiveModel,
                    prompt = resolveAiChatPrompt(settings.aiChatPrompt.value),
                    articleTitle = "AI 每日简报 · $dateLabel",
                    feedName = record.displayScopeLabel(),
                    articleLink = null,
                    articlePublishedAt = dateLabel,
                    articleContent = briefContext,
                    includeFullContent = true,
                    selectedSnippet = focusSnippet,
                    history = historyBeforeQuestion,
                    userQuestion = userQuestion,
                    webSearchEnabled = webSearchEnabled,
                    thinkingEnabled = thinkingEnabled,
                    onProgress = onProgress,
                )
        ) {
            is ApiResult.Success -> {
                val assistantMessage =
                    dailyBriefChatStore.appendMessage(
                        cacheKey = record.cacheKey,
                        role = AI_CHAT_ROLE_ASSISTANT,
                        content = result.data.content,
                        contextType = contextType,
                    )
                ApiResult.Success(assistantMessage to result.data)
            }
            is ApiResult.BizError -> ApiResult.BizError(result.exception)
            is ApiResult.NetworkError -> ApiResult.NetworkError(result.exception)
            is ApiResult.UnknownError -> ApiResult.UnknownError(result.throwable)
        }
    }

    suspend fun queryCachedDayKeys(
        scope: DailyBriefScope,
        explicitAccountId: Int? = null,
    ): Set<String> {
        pruneIfNeeded()
        val accountId = explicitAccountId ?: accountService.getCurrentAccountId()
        val prefix =
            buildDailyBriefCacheScopePrefix(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
            )
        return extractCachedDailyBriefDayKeysForScope(
            cachedKeys = dailyBriefCacheStore.cachedKeys(),
            scopePrefix = prefix,
        )
    }

    suspend fun queryCachedRecordsByDayKey(scope: DailyBriefScope): Map<String, DailyBriefRecord> {
        pruneIfNeeded()
        val accountId = accountService.getCurrentAccountId()
        val prefix =
            buildDailyBriefCacheScopePrefix(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
            )
        return dailyBriefCacheStore
            .listAll()
            .filter { it.cacheKey.startsWith(prefix) }
            .associateBy { it.dayKey }
    }

    suspend fun queryArticlesForDate(
        date: Date,
        scope: DailyBriefScope,
        pendingSummaryResolver: (String) -> String? = { null },
        resolvedFilterAndSources: Pair<DailyBriefSourceFilter, List<GroupWithFeed>>? = null,
        explicitAccountId: Int? = null,
    ): List<ArticleWithFeed> {
        val (start, end) = date.toLocalDayBounds()
        val accountId = explicitAccountId ?: accountService.getCurrentAccountId()
        val (effectiveFilter, groupsWithFeeds) =
            resolvedFilterAndSources
                ?: resolveEffectiveSourceFilterWithSources(scope = scope, accountId = accountId)
        val trimmedSearch = scope.searchContent?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedFeedFilter =
            resolveEffectiveDailyBriefFeedFilter(
                filter = effectiveFilter,
                groupsWithFeeds = groupsWithFeeds,
            )
        val rows: List<ArticleWithFeed> =
            when (resolvedFeedFilter) {
                ResolvedDailyBriefFeedFilter.All ->
                    articleDao.queryArticleWithFeedByDateRange(
                        accountId = accountId,
                        groupId = scope.groupId,
                        feedId = scope.feedId,
                        filterIndex = scope.filterIndex,
                        searchContent = trimmedSearch,
                        start = start,
                        end = end,
                        sortAscending = scope.sortAscending,
                    )
                ResolvedDailyBriefFeedFilter.Empty -> emptyList()
                is ResolvedDailyBriefFeedFilter.IncludeFeeds ->
                    queryIncludedFeedArticlesForDate(
                        accountId = accountId,
                        scope = scope,
                        trimmedSearch = trimmedSearch,
                        start = start,
                        end = end,
                        includedFeedIds = resolvedFeedFilter.feedIds,
                    )
                is ResolvedDailyBriefFeedFilter.ExcludeFeeds ->
                    if (resolvedFeedFilter.feedIds.size <= SQL_FEED_CHUNK_SIZE) {
                        articleDao.queryArticleWithFeedByDateRangeByExcludedFeeds(
                            accountId = accountId,
                            groupId = scope.groupId,
                            feedId = scope.feedId,
                            filterIndex = scope.filterIndex,
                            searchContent = trimmedSearch,
                            start = start,
                            end = end,
                            excludedFeedIds = resolvedFeedFilter.feedIds,
                            sortAscending = scope.sortAscending,
                        )
                    } else {
                        val excludedSet = resolvedFeedFilter.feedIds.toHashSet()
                        val includedFeedIds =
                            groupsWithFeeds
                                .flatMap { gwf -> gwf.feeds.map { it.id } }
                                .filterNot { it in excludedSet }
                                .distinct()
                        queryIncludedFeedArticlesForDate(
                            accountId = accountId,
                            scope = scope,
                            trimmedSearch = trimmedSearch,
                            start = start,
                            end = end,
                            includedFeedIds = includedFeedIds,
                        )
                    }
            }
        val effectiveRows =
            if (scope.filterIndex == Filter.Unread.index) {
                filterUnreadArticlesWithDiffMap(rows, diffMapHolder.diffMap.toMap())
            } else {
                rows
            }
        return effectiveRows
            .map { articleWithFeed ->
                val pending = pendingSummaryResolver(articleWithFeed.article.id)
                if (pending == null || articleWithFeed.article.aiSummary == pending) {
                    articleWithFeed
                } else {
                    articleWithFeed.copy(article = articleWithFeed.article.copy(aiSummary = pending))
                }
            }
    }

    suspend fun queryUnreadArticleIdsForDate(
        date: Date,
        scope: DailyBriefScope,
    ): Set<String> {
        val articles =
            if (scope.filterIndex == Filter.Starred.index) {
                val rows = queryArticlesForDate(date = date, scope = scope)
                filterUnreadArticlesWithDiffMap(rows, diffMapHolder.diffMap.toMap())
            } else {
                queryArticlesForDate(
                    date = date,
                    scope = scope.copy(filterIndex = Filter.Unread.index),
                )
            }
        return articles.mapTo(linkedSetOf()) { it.article.id }
    }

    suspend fun queryUnreadCountsByDayKey(scope: DailyBriefScope): Map<String, Int> {
        if (scope.filterIndex == Filter.Starred.index) return emptyMap()
        val accountId = accountService.getCurrentAccountId()
        val unreadScope = scope.copy(filterIndex = Filter.Unread.index)
        val baseCounts =
            queryAvailableDates(scope = unreadScope, explicitAccountId = accountId)
                .associate { formatDailyBriefDayKey(it.date) to it.articleCount }
        val diffs = diffMapHolder.diffMap.toMap()
        if (diffs.isEmpty()) return baseCounts
        val (effectiveFilter, groupsWithFeeds) =
            resolveEffectiveSourceFilterWithSources(scope = unreadScope, accountId = accountId)
        val resolvedFeedFilter =
            resolveEffectiveDailyBriefFeedFilter(
                filter = effectiveFilter,
                groupsWithFeeds = groupsWithFeeds,
            )
        if (resolvedFeedFilter is ResolvedDailyBriefFeedFilter.Empty) return emptyMap()
        val trimmedSearch = unreadScope.searchContent?.trim()?.takeIf { it.isNotEmpty() }
        val matchingDiffArticles =
            diffs.keys
                .chunked(SQL_FEED_CHUNK_SIZE)
                .flatMap { chunk ->
                    articleDao.queryArticleWithFeedByIds(accountId = accountId, ids = chunk)
                }
                .filter { articleWithFeed ->
                    if (
                        unreadScope.groupId != null &&
                            articleWithFeed.feed.groupId != unreadScope.groupId
                    ) {
                        return@filter false
                    }
                    if (
                        unreadScope.feedId != null &&
                            articleWithFeed.feed.id != unreadScope.feedId
                    ) {
                        return@filter false
                    }
                    val feedMatches =
                        when (resolvedFeedFilter) {
                            ResolvedDailyBriefFeedFilter.All -> true
                            ResolvedDailyBriefFeedFilter.Empty -> false
                            is ResolvedDailyBriefFeedFilter.IncludeFeeds ->
                                articleWithFeed.feed.id in resolvedFeedFilter.feedIds
                            is ResolvedDailyBriefFeedFilter.ExcludeFeeds ->
                                articleWithFeed.feed.id !in resolvedFeedFilter.feedIds
                        }
                    if (!feedMatches) return@filter false
                    if (trimmedSearch != null) {
                        val a = articleWithFeed.article
                        a.title.contains(trimmedSearch, ignoreCase = true) ||
                            a.shortDescription.contains(trimmedSearch, ignoreCase = true) ||
                            a.rawDescription.contains(trimmedSearch, ignoreCase = true)
                    } else {
                        true
                    }
                }
        return applyDiffMapToUnreadCountsByDay(baseCounts, matchingDiffArticles, diffs)
    }

    private suspend fun queryIncludedFeedArticlesForDate(
        accountId: Int,
        scope: DailyBriefScope,
        trimmedSearch: String?,
        start: Date,
        end: Date,
        includedFeedIds: List<String>,
    ): List<ArticleWithFeed> {
        if (includedFeedIds.isEmpty()) return emptyList()
        if (includedFeedIds.size <= SQL_FEED_CHUNK_SIZE) {
            return articleDao.queryArticleWithFeedByDateRangeByIncludedFeeds(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = trimmedSearch,
                start = start,
                end = end,
                includedFeedIds = includedFeedIds,
                sortAscending = scope.sortAscending,
            )
        }
        val combined =
            includedFeedIds.chunked(SQL_FEED_CHUNK_SIZE).flatMap { chunk ->
                articleDao.queryArticleWithFeedByDateRangeByIncludedFeeds(
                    accountId = accountId,
                    groupId = scope.groupId,
                    feedId = scope.feedId,
                    filterIndex = scope.filterIndex,
                    searchContent = trimmedSearch,
                    start = start,
                    end = end,
                    includedFeedIds = chunk,
                    sortAscending = scope.sortAscending,
                )
            }
        return if (scope.sortAscending) {
            combined.sortedBy { it.article.date.time }
        } else {
            combined.sortedByDescending { it.article.date.time }
        }
    }

    suspend fun getCachedRecord(date: Date, scope: DailyBriefScope): DailyBriefRecord? {
        pruneIfNeeded()
        val accountId = accountService.getCurrentAccountId()
        val cacheKey =
            buildDailyBriefCacheKey(
                accountId = accountId,
                groupId = scope.groupId,
                feedId = scope.feedId,
                filterIndex = scope.filterIndex,
                searchContent = scope.searchContent,
                dayKey = formatDailyBriefDayKey(date),
            )
        return dailyBriefCacheStore.get(cacheKey)
    }

    suspend fun generateAndCache(
        date: Date,
        dateLabel: String,
        scope: DailyBriefScope,
        articles: List<ArticleWithFeed>,
        resolvedEffectiveFilter: DailyBriefSourceFilter? = null,
        explicitAccountId: Int? = null,
        explicitCacheKey: String? = null,
        onCandidatesReady: (Int) -> Unit = {},
    ): DailyBriefGenerateResult {
        if (articles.isEmpty()) return DailyBriefGenerateResult.Empty
        val aiConfig = settingsProvider.settings.resolveAiConfig(AiFeatureScene.DAILY_BRIEF)
        if (!aiConfig.isConfigured) return DailyBriefGenerateResult.NotConfigured

        val accountId = explicitAccountId ?: accountService.getCurrentAccountId()
        val dayKey = formatDailyBriefDayKey(date)
        val cacheKey =
            explicitCacheKey
                ?: buildDailyBriefCacheKey(
                    accountId = accountId,
                    groupId = scope.groupId,
                    feedId = scope.feedId,
                    filterIndex = scope.filterIndex,
                    searchContent = scope.searchContent,
                    dayKey = dayKey,
                )

        val effectiveFilter =
            resolvedEffectiveFilter
                ?: resolveEffectiveSourceFilter(scope = scope, explicitAccountId = accountId)
        val filterSummary = formatDailyBriefSourceFilterBadgeText(effectiveFilter).orEmpty()
        val effectiveScopeLabel =
            if (filterSummary.isBlank()) {
                scope.scopeLabel
            } else {
                "${scope.scopeLabel} · $filterSummary"
            }

        val maxArticles = settingsProvider.settings.dailyBriefMaxArticles.count
        val candidates =
            selectDailyBriefCandidates(
                articles = articles,
                maxArticles = maxArticles,
                maxTotalChars = resolveDailyBriefMaxTotalChars(maxArticles),
            )
        onCandidatesReady(candidates.size)

        return when (
            val result =
                aiDailyBriefRepository.generateDailyBrief(
                    baseUrl = aiConfig.baseUrl,
                    apiKey = aiConfig.apiKey,
                    model = aiConfig.effectiveModel,
                    dateLabel = dateLabel,
                    scopeLabel = effectiveScopeLabel,
                    candidates = candidates,
                    prompt = settingsProvider.settings.aiDailyBriefPrompt.value,
                )
        ) {
            is ApiResult.Success -> {
                val articleById = articles.associateBy { it.article.id }
                val record =
                    DailyBriefRecord(
                        cacheKey = cacheKey,
                        dayKey = dayKey,
                        dateMillis = date.time,
                        scopeLabel = scope.scopeLabel,
                        generatedAtMillis = System.currentTimeMillis(),
                        totalArticleCount = articles.size,
                        analyzedArticleCount = candidates.size,
                        headline = result.data.headline,
                        topics = result.data.topics,
                        sourceArticles =
                            candidates.map { candidate ->
                                val rawArticle = articleById[candidate.articleId]
                                val isTraditional =
                                    if (rawArticle != null) {
                                        TraditionalChineseConverter.shouldConvert(
                                            rawArticle.article.title,
                                            rawArticle.article.shortDescription,
                                            rawArticle.article.rawDescription,
                                            rawArticle.feed.name,
                                        )
                                    } else {
                                        TraditionalChineseConverter.shouldConvert(
                                            candidate.title,
                                            candidate.feedName,
                                        )
                                    }
                                DailyBriefSourceArticle(
                                    articleId = candidate.articleId,
                                    title = candidate.title,
                                    feedName = candidate.feedName,
                                    link = candidate.link,
                                    publishedAtMillis = candidate.publishedAtMillis,
                                    isTraditionalChinese = isTraditional,
                                )
                            },
                        rawFallbackMarkdown = result.data.rawFallbackMarkdown,
                        sourceFilterSignature = effectiveFilter.signature(),
                        sourceFilterLabel = filterSummary,
                    )
                val evictedKeys =
                    dailyBriefCacheStore.put(
                        record = record,
                        globalRetentionDays = settingsProvider.settings.dailyBriefGlobalRetention.days,
                        unreadRetentionDays = settingsProvider.settings.dailyBriefUnreadRetention.days,
                    )
                if (evictedKeys.isNotEmpty()) {
                    try {
                        dailyBriefChatStore.removeSessions(evictedKeys)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Timber.w(e, "Failed to remove evicted brief chat sessions")
                    }
                }
                DailyBriefGenerateResult.Success(record, fromCache = false)
            }
            is ApiResult.BizError ->
                DailyBriefGenerateResult.Error(
                    result.exception.message
                        ?: context.getString(R.string.daily_brief_error_generate_failed)
                )
            is ApiResult.NetworkError ->
                DailyBriefGenerateResult.Error(
                    result.exception.message
                        ?: context.getString(R.string.daily_brief_error_network)
                )
            is ApiResult.UnknownError ->
                DailyBriefGenerateResult.Error(
                    result.throwable.message
                        ?: context.getString(R.string.daily_brief_error_unknown)
                )
        }
    }

    suspend fun articleExists(articleId: String): Boolean =
        rssService.get().findArticleById(articleId) != null

    fun buildTtsQueueItem(record: DailyBriefRecord, dateLabel: String): TtsQueueItem {
        val conversionMode = settingsProvider.settings.readingTraditionalChineseConversion
        val effectiveRecord = convertDailyBriefRecordForDisplay(record, conversionMode)
        val normalizedDateLabel = formatDailyBriefTtsDateLabel(effectiveRecord.dateMillis)
        val html = buildDailyBriefTtsHtml(record = effectiveRecord, dateLabel = normalizedDateLabel)
        val displayScope = effectiveRecord.displayScopeLabel()
        return TtsQueueItem(
            articleId = "$DAILY_BRIEF_TTS_ID_PREFIX${record.cacheKey}",
            title =
                formatDailyBriefTtsTitle(
                    dateMillis = effectiveRecord.dateMillis,
                    headline = effectiveRecord.headline,
                    scopeLabel = displayScope,
                ),
            feedName = displayScope,
            publishedAtMillis = effectiveRecord.dateMillis,
            contentType = TtsQueueContentType.DailyBrief,
            summaryHtmlContent = html,
            estimatedDurationMs = charsToMs(htmlSegmentCharCounts(html).sum()),
        )
    }

    fun playWithTts(record: DailyBriefRecord, dateLabel: String) {
        val queueItem = buildTtsQueueItem(record = record, dateLabel = dateLabel)
        ttsQueueController.playNow(queueItem, mode = TtsQueueMode.DailyBrief)
    }

    suspend fun buildCachedTtsQueueItems(
        dateLabelFormatter: (Date) -> String,
        scopeFilter: TtsDailyBriefScopeFilter? = null,
    ): List<TtsQueueItem> {
        pruneIfNeeded()
        val accountId = accountService.getCurrentAccountId()
        val accountPrefix = "acc=$accountId|"
        return dailyBriefCacheStore
            .listAll()
            .filter { record ->
                if (!record.cacheKey.startsWith(accountPrefix)) return@filter false
                if (scopeFilter == null) return@filter true
                val parsed = parseDailyBriefCacheKey(record.cacheKey) ?: return@filter false
                val isGlobal =
                    parsed.groupId == null &&
                        parsed.feedId == null &&
                        parsed.searchContent == null
                if (!isGlobal) return@filter false
                when (scopeFilter) {
                    TtsDailyBriefScopeFilter.All -> parsed.filterIndex == Filter.All.index
                    TtsDailyBriefScopeFilter.Unread -> parsed.filterIndex == Filter.Unread.index
                }
            }
            .sortedWith(
                compareByDescending<DailyBriefRecord> { it.dayKey }
                    .thenByDescending { it.generatedAtMillis }
            )
            .map { record ->
                buildTtsQueueItem(
                    record = record,
                    dateLabel = dateLabelFormatter(Date(record.dateMillis)),
                )
            }
    }

    suspend fun generateLatestBriefForTts(
        scopeFilter: TtsDailyBriefScopeFilter,
        scopeLabel: String,
        dateLabelFormatter: (Date) -> String,
        forceRegenerate: Boolean = true,
    ): DailyBriefGenerateResult {
        pruneIfNeeded()
        val filterIndex =
            when (scopeFilter) {
                TtsDailyBriefScopeFilter.All -> Filter.All.index
                TtsDailyBriefScopeFilter.Unread -> Filter.Unread.index
            }
        val sortAscending =
            scopeFilter == TtsDailyBriefScopeFilter.Unread &&
                settingsProvider.settings.flowSortUnreadArticles.value
        val scope =
            DailyBriefScope(
                groupId = null,
                feedId = null,
                filterIndex = filterIndex,
                searchContent = null,
                sortAscending = sortAscending,
                scopeLabel = scopeLabel,
            )
        val dates = queryAvailableDates(scope)
        val targetDate =
            dates.maxByOrNull { formatDailyBriefDayKey(it.date) }?.date
                ?: return DailyBriefGenerateResult.Empty
        return runCoordinatedGeneration(
            date = targetDate,
            dateLabel = dateLabelFormatter(targetDate),
            scope = scope,
            forceRegenerate = forceRegenerate,
            emitCompletionEvent = false,
        )
    }

    suspend fun resolveDetailTargetByTtsArticleId(
        ttsArticleId: String,
    ): DailyBriefDetailTarget? {
        if (!isSyntheticDailyBriefArticleId(ttsArticleId)) return null
        val cacheKey = ttsArticleId.removePrefix(DAILY_BRIEF_TTS_ID_PREFIX)
        val parsed = parseDailyBriefCacheKey(cacheKey) ?: return null
        if (parsed.accountId != accountService.getCurrentAccountId()) return null
        val record = dailyBriefCacheStore.get(cacheKey) ?: return null
        return DailyBriefDetailTarget(
            dateMillis = record.dateMillis,
            groupId = parsed.groupId,
            feedId = parsed.feedId,
            filterIndex = parsed.filterIndex,
            searchContent = parsed.searchContent,
            scopeLabel = record.baseScopeLabel(),
        )
    }

    private fun Date.toLocalDayBounds(): Pair<Date, Date> {
        val calendar =
            Calendar.getInstance().apply {
                time = this@toLocalDayBounds
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
        val start = calendar.time
        calendar.add(Calendar.DAY_OF_MONTH, 1)
        return start to calendar.time
    }

    companion object {
        private const val SQL_FEED_CHUNK_SIZE = 500
    }
}
