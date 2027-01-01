package me.ash.reader.ui.page.home.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.model.group.Group
import me.ash.reader.domain.repository.AiChatRepository
import me.ash.reader.domain.repository.AiChatStreamPhase
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.repository.GroupDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.infrastructure.android.GlobalAiAssistantPrefs
import me.ash.reader.infrastructure.android.GlobalAiAssistantStore
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueController
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueMode
import me.ash.reader.infrastructure.android.ttsqueue.buildSummaryHtmlContent
import me.ash.reader.infrastructure.android.ttsqueue.charsToMs
import me.ash.reader.infrastructure.android.ttsqueue.toQueueItem
import me.ash.reader.infrastructure.android.ttsqueue.toSummaryQueueItem
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.di.MainDispatcher
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.preference.resolveAiConfig
import me.ash.reader.infrastructure.rss.ReaderCacheHelper
import me.ash.reader.ui.page.home.reading.extractAiSummaryPlainText
import me.ash.reader.ui.page.home.search.SearchTimeRange
import me.ash.reader.ui.page.home.search.resolveSearchSinceDate

data class GlobalAiAssistantUiState(
    val activeSession: GlobalAiSession? = null,
    val sessions: List<GlobalAiSession> = emptyList(),
    val groups: List<Group> = emptyList(),
    val scope: GlobalAiScope = GlobalAiScope.TODAY,
    val selectedGroupId: String? = null,
    val input: String = "",
    val webSearchEnabled: Boolean = false,
    val thinkingEnabled: Boolean = false,
    val maxContextArticles: Int = DEFAULT_GLOBAL_AI_MAX_ARTICLES,
    val autoExpandScope: Boolean = true,
    val autoDeepReadFollowUp: Boolean = true,
    val customQuickPrompts: List<GlobalAiQuickPrompt> = emptyList(),
    val activeModelName: String = "",
    val isSending: Boolean = false,
    val streamPhase: AiChatStreamPhase? = null,
    val streamingPartialText: String = "",
    val retrievedArticleCount: Int = 0,
    val autoExpandedNotice: Boolean = false,
    val deepReadNoticeCount: Int = 0,
    val error: String? = null,
) {
    val messages: List<GlobalAiMessage>
        get() = activeSession?.messages.orEmpty()

    val latestAssistantMessage: GlobalAiMessage?
        get() = messages.lastOrNull { !it.isUser }

    val selectedGroupName: String?
        get() = groups.firstOrNull { it.id == selectedGroupId }?.name
}

private data class RetrievalOutcome(
    val articles: List<ArticleWithFeed>,
    val autoExpanded: Boolean,
)

@HiltViewModel
class GlobalAiAssistantViewModel
@Inject
constructor(
    private val accountService: AccountService,
    private val articleDao: ArticleDao,
    private val groupDao: GroupDao,
    private val aiChatRepository: AiChatRepository,
    private val readerCacheHelper: ReaderCacheHelper,
    private val ttsQueueController: TtsQueueController,
    private val store: GlobalAiAssistantStore,
    private val settingsProvider: SettingsProvider,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    @MainDispatcher private val mainDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GlobalAiAssistantUiState())
    val uiState: StateFlow<GlobalAiAssistantUiState> = _uiState.asStateFlow()

    private var sendJob: Job? = null

    init {
        loadInitialData()
    }

    fun refreshModelInfo() {
        val chatConfig = settingsProvider.settings.resolveAiConfig(AiFeatureScene.CHAT)
        _uiState.update { it.copy(activeModelName = chatConfig.effectiveModel.trim()) }
    }

    private fun loadInitialData() {
        viewModelScope.launch(ioDispatcher) {
            val accountId = accountService.getCurrentAccountId()
            val prefs = store.loadPrefs()
            val sessions = store.loadSessions(accountId)
            val groups = groupDao.queryAll(accountId)
            val validGroupId =
                prefs.selectedGroupId?.takeIf { gid -> groups.any { it.id == gid } }
            val chatConfig = settingsProvider.settings.resolveAiConfig(AiFeatureScene.CHAT)
            _uiState.update { state ->
                val active = state.activeSession ?: sessions.firstOrNull()
                val activeGroupId =
                    active?.groupId?.takeIf { gid -> groups.any { it.id == gid } } ?: validGroupId
                state.copy(
                    sessions = sessions,
                    groups = groups,
                    activeSession = active,
                    scope = active?.scope ?: prefs.scope,
                    selectedGroupId = activeGroupId,
                    webSearchEnabled = prefs.webSearchEnabled,
                    thinkingEnabled = prefs.thinkingEnabled,
                    maxContextArticles = prefs.maxContextArticles,
                    autoExpandScope = prefs.autoExpandScope,
                    autoDeepReadFollowUp = prefs.autoDeepReadFollowUp,
                    customQuickPrompts = prefs.customQuickPrompts,
                    activeModelName = chatConfig.effectiveModel.trim(),
                )
            }
        }
    }

    fun updateInput(text: String) {
        _uiState.update { it.copy(input = text, error = null) }
    }

    fun setScope(scope: GlobalAiScope) {
        _uiState.update { state ->
            state.copy(
                scope = scope,
                activeSession = state.activeSession?.copy(scope = scope),
                error = null,
            )
        }
        persistPrefs()
    }

    fun selectGroup(groupId: String?) {
        _uiState.update { state ->
            state.copy(
                selectedGroupId = groupId,
                activeSession = state.activeSession?.copy(groupId = groupId),
                error = null,
            )
        }
        persistPrefs()
    }

    fun toggleWebSearch() {
        _uiState.update { it.copy(webSearchEnabled = !it.webSearchEnabled) }
        persistPrefs()
    }

    fun toggleThinking() {
        _uiState.update { it.copy(thinkingEnabled = !it.thinkingEnabled) }
        persistPrefs()
    }

    fun setMaxContextArticles(count: Int) {
        val normalized = normalizeGlobalAiMaxArticles(count)
        _uiState.update { it.copy(maxContextArticles = normalized) }
        persistPrefs()
    }

    fun toggleAutoExpandScope() {
        _uiState.update { it.copy(autoExpandScope = !it.autoExpandScope) }
        persistPrefs()
    }

    fun toggleAutoDeepReadFollowUp() {
        _uiState.update { it.copy(autoDeepReadFollowUp = !it.autoDeepReadFollowUp) }
        persistPrefs()
    }

    fun addCustomQuickPrompt(prompt: String, scope: GlobalAiScope?) {
        val trimmed = prompt.trim()
        if (trimmed.isEmpty()) return
        _uiState.update { state ->
            val next =
                (state.customQuickPrompts +
                    GlobalAiQuickPrompt(
                        id = UUID.randomUUID().toString(),
                        prompt = trimmed,
                        scope = scope,
                    )).take(12)
            state.copy(customQuickPrompts = next)
        }
        persistPrefs()
    }

    fun removeCustomQuickPrompt(id: String) {
        _uiState.update { state ->
            state.copy(customQuickPrompts = state.customQuickPrompts.filterNot { it.id == id })
        }
        persistPrefs()
    }

    fun resetCustomQuickPrompts() {
        _uiState.update { it.copy(customQuickPrompts = emptyList()) }
        persistPrefs()
    }

    private fun persistPrefs() {
        val current = _uiState.value
        val prefs =
            GlobalAiAssistantPrefs(
                scope = current.scope,
                selectedGroupId = current.selectedGroupId,
                webSearchEnabled = current.webSearchEnabled,
                thinkingEnabled = current.thinkingEnabled,
                maxContextArticles = current.maxContextArticles,
                autoExpandScope = current.autoExpandScope,
                autoDeepReadFollowUp = current.autoDeepReadFollowUp,
                customQuickPrompts = current.customQuickPrompts,
            )
        viewModelScope.launch(ioDispatcher) { store.savePrefs(prefs) }
    }

    fun startNewSession() {
        sendJob?.cancel()
        sendJob = null
        _uiState.update {
            it.copy(
                activeSession = null,
                input = "",
                isSending = false,
                streamPhase = null,
                streamingPartialText = "",
                retrievedArticleCount = 0,
                autoExpandedNotice = false,
                deepReadNoticeCount = 0,
                error = null,
            )
        }
    }

    fun selectSession(sessionId: String) {
        sendJob?.cancel()
        sendJob = null
        _uiState.update { state ->
            val target = state.sessions.firstOrNull { it.id == sessionId } ?: return@update state
            val validGroupId =
                target.groupId?.takeIf { gid -> state.groups.any { it.id == gid } }
            state.copy(
                activeSession = target,
                scope = target.scope,
                selectedGroupId = validGroupId,
                isSending = false,
                streamPhase = null,
                streamingPartialText = "",
                error = null,
            )
        }
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch(ioDispatcher) {
            val accountId = accountService.getCurrentAccountId()
            val updated = store.deleteSession(accountId, sessionId)
            _uiState.update { state ->
                val nextActive =
                    if (state.activeSession?.id == sessionId) {
                        updated.firstOrNull()
                    } else {
                        state.activeSession
                    }
                state.copy(
                    sessions = updated,
                    activeSession = nextActive,
                    scope = nextActive?.scope ?: state.scope,
                )
            }
        }
    }

    fun stopGenerating() {
        sendJob?.cancel()
        sendJob = null
        _uiState.update {
            it.copy(
                isSending = false,
                streamPhase = null,
                streamingPartialText = "",
            )
        }
    }

    fun regenerateLastReply(
        scopeLabel: String,
        forceWebSearch: Boolean = false,
    ) {
        val snapshot = _uiState.value
        val activeSession = snapshot.activeSession ?: return
        if (snapshot.isSending) return
        val lastUserIndex = activeSession.messages.indexOfLast { it.isUser }
        if (lastUserIndex < 0) return
        val lastQuestion = activeSession.messages[lastUserIndex].content
        val trimmedMessages = activeSession.messages.take(lastUserIndex)
        val resetSession = activeSession.copy(messages = trimmedMessages)
        _uiState.update { it.copy(activeSession = resetSession) }
        sendQuestion(
            questionOverride = lastQuestion,
            scopeLabel = scopeLabel,
            webSearchOverride = if (forceWebSearch) true else null,
        )
    }

    fun enqueueCitedArticlesToTts(
        articles: List<GlobalAiCitedArticle>,
        mode: GlobalAiTtsEnqueueMode,
        onComplete: (Int) -> Unit,
    ) {
        if (articles.isEmpty()) {
            onComplete(0)
            return
        }
        viewModelScope.launch(ioDispatcher) {
            val resolved =
                articles
                    .distinctBy { it.articleId }
                    .mapNotNull { cited -> articleDao.queryById(cited.articleId) }
            var addedCount = 0
            when (mode) {
                GlobalAiTtsEnqueueMode.FULL_TEXT -> {
                    resolved.forEach { item ->
                        ttsQueueController.enqueue(item.toQueueItem(), TtsQueueMode.Normal)
                        addedCount++
                    }
                }
                GlobalAiTtsEnqueueMode.SUMMARY -> {
                    val summaryItems =
                        resolved.mapNotNull { item ->
                            val summaryText =
                                item.article.aiSummary?.takeIf { it.isNotBlank() }
                                    ?: extractAiSummaryPlainText(
                                        item.article.shortDescription.ifBlank {
                                            item.article.rawDescription
                                        }
                                    ).take(600)
                            if (summaryText.isBlank()) return@mapNotNull null
                            val html =
                                buildSummaryHtmlContent(
                                    title = item.article.title,
                                    feedName = item.feed.name,
                                    summary = summaryText,
                                )
                            val durationMs =
                                charsToMs(
                                    (item.article.title.length + summaryText.length)
                                        .coerceAtLeast(30)
                                )
                            item.toSummaryQueueItem(
                                summaryHtmlContent = html,
                                estimatedDurationMs = durationMs,
                            )
                        }
                    if (summaryItems.isNotEmpty()) {
                        ttsQueueController.appendCommuteQueue(summaryItems)
                        addedCount = summaryItems.size
                    }
                }
            }
            withContext(mainDispatcher) {
                onComplete(addedCount)
            }
        }
    }

    fun sendQuestion(
        questionOverride: String? = null,
        scopeLabel: String,
        webSearchOverride: Boolean? = null,
    ) {
        val snapshot = _uiState.value
        val question = (questionOverride ?: snapshot.input).trim()
        if (question.isEmpty() || snapshot.isSending) return

        val settings = settingsProvider.settings
        val chatConfig = settings.resolveAiConfig(AiFeatureScene.CHAT)
        if (!chatConfig.isConfigured) {
            _uiState.update { it.copy(error = "请先在 AI 设置中配置 API 地址、密钥和模型") }
            return
        }

        val now = System.currentTimeMillis()
        val accountId = accountService.getCurrentAccountId()
        val effectiveWebSearch = webSearchOverride ?: snapshot.webSearchEnabled
        val userMsg =
            GlobalAiMessage(
                id = UUID.randomUUID().toString(),
                isUser = true,
                content = question,
                createdAtMillis = now,
            )
        val priorMessages = snapshot.activeSession?.messages.orEmpty()
        val previousAssistantCitations =
            priorMessages.lastOrNull { !it.isUser }?.citedArticles.orEmpty()
        val baseSession =
            snapshot.activeSession?.copy(
                scope = snapshot.scope,
                groupId = snapshot.selectedGroupId,
                updatedAtMillis = now,
                messages = priorMessages + userMsg,
            )
                ?: GlobalAiSession(
                    id = UUID.randomUUID().toString(),
                    accountId = accountId,
                    title = question.take(28),
                    scope = snapshot.scope,
                    groupId = snapshot.selectedGroupId,
                    updatedAtMillis = now,
                    messages = listOf(userMsg),
                )

        val fullScopeLabel =
            snapshot.selectedGroupName?.let { "$scopeLabel · $it" } ?: scopeLabel

        _uiState.update {
            it.copy(
                activeSession = baseSession,
                activeModelName = chatConfig.effectiveModel.trim(),
                input = if (questionOverride == null) "" else it.input,
                isSending = true,
                streamPhase = AiChatStreamPhase.Connecting,
                streamingPartialText = "",
                autoExpandedNotice = false,
                deepReadNoticeCount = 0,
                error = null,
            )
        }

        sendJob =
            viewModelScope.launch(ioDispatcher) {
                try {
                    val savedAfterUser = store.upsertSession(baseSession)
                    _uiState.update { it.copy(sessions = savedAfterUser) }

                    val maxArticles = snapshot.maxContextArticles
                    val retrieval =
                        retrieveCandidateArticles(
                            accountId = accountId,
                            scope = snapshot.scope,
                            groupId = snapshot.selectedGroupId,
                            question = question,
                            maxArticles = maxArticles,
                            autoExpandScope = snapshot.autoExpandScope,
                        )

                    val deepReadSnippetAndCount =
                        if (snapshot.autoDeepReadFollowUp && previousAssistantCitations.isNotEmpty()) {
                            loadFollowUpDeepReadSnippet(
                                accountId = accountId,
                                question = question,
                                previousCitations = previousAssistantCitations,
                            )
                        } else {
                            null to 0
                        }
                    val deepReadSnippet = deepReadSnippetAndCount.first
                    val deepReadCount = deepReadSnippetAndCount.second

                    val effectiveScopeLabel =
                        if (retrieval.autoExpanded) {
                            "$fullScopeLabel（已自动扩圈）"
                        } else {
                            fullScopeLabel
                        }

                    val (articleContext, contextCitations) =
                        buildGlobalAiArticleContext(
                            scopeLabel = effectiveScopeLabel,
                            articles = retrieval.articles,
                            maxArticles = maxArticles,
                        )
                    val dateRangeLabel = computeArticleDateRangeLabel(retrieval.articles)

                    _uiState.update {
                        it.copy(
                            retrievedArticleCount = contextCitations.size,
                            autoExpandedNotice = retrieval.autoExpanded,
                            deepReadNoticeCount = deepReadCount,
                        )
                    }

                    val historyMessages =
                        priorMessages.takeLast(8).map { msg ->
                            AiChatMessage(
                                articleId = baseSession.id,
                                role = if (msg.isUser) "user" else "assistant",
                                content = msg.content,
                                contextType = "full",
                                createdAt = Date(msg.createdAtMillis),
                            )
                        }

                    val prompt =
                        buildGlobalAiAssistantPrompt(
                            valueScoreCriteria = settings.aiValueScoreCriteria.value
                        )

                    val result =
                        aiChatRepository.requestReplyStreaming(
                            baseUrl = chatConfig.baseUrl,
                            apiKey = chatConfig.apiKey,
                            model = chatConfig.effectiveModel,
                            prompt = prompt,
                            articleTitle = "ReadYouAI 本地文章库（$effectiveScopeLabel）",
                            feedName = "全局 AI 助手",
                            articleLink = null,
                            articleContent = articleContext,
                            includeFullContent = true,
                            selectedSnippet = deepReadSnippet,
                            history = historyMessages,
                            userQuestion = question,
                            webSearchEnabled = effectiveWebSearch,
                            thinkingEnabled = snapshot.thinkingEnabled,
                            onProgress = { progress ->
                                _uiState.update { state ->
                                    state.copy(
                                        streamPhase = progress.phase,
                                        streamingPartialText = progress.partialText,
                                    )
                                }
                            },
                        )

                    when (result) {
                        is ApiResult.Success -> {
                            val replyContent = result.data.content.trim()
                            val combinedCitations =
                                if (contextCitations.isNotEmpty()) {
                                    contextCitations
                                } else {
                                    previousAssistantCitations
                                }
                            val citedIndices =
                                extractCitedArticleIndices(replyContent, combinedCitations.size)
                            val citedArticles =
                                citedIndices.mapNotNull { idx ->
                                    combinedCitations.firstOrNull { it.index == idx }
                                }
                            val retrievalMeta =
                                GlobalAiRetrievalMeta(
                                    retrievedCount = contextCitations.size,
                                    dateRangeLabel = dateRangeLabel,
                                    scopeLabel = fullScopeLabel,
                                    autoExpanded = retrieval.autoExpanded,
                                    deepReadCount = deepReadCount,
                                    candidates = contextCitations,
                                )
                            val assistantMsg =
                                GlobalAiMessage(
                                    id = UUID.randomUUID().toString(),
                                    isUser = false,
                                    content = replyContent,
                                    createdAtMillis = System.currentTimeMillis(),
                                    citedArticles = citedArticles,
                                    retrievalMeta = retrievalMeta,
                                )
                            val updatedSession =
                                baseSession.copy(
                                    updatedAtMillis = System.currentTimeMillis(),
                                    messages = baseSession.messages + assistantMsg,
                                )
                            val savedSessions = store.upsertSession(updatedSession)
                            _uiState.update {
                                it.copy(
                                    activeSession = updatedSession,
                                    sessions = savedSessions,
                                    isSending = false,
                                    streamPhase = null,
                                    streamingPartialText = "",
                                    error = null,
                                )
                            }
                        }
                        is ApiResult.BizError -> {
                            _uiState.update {
                                it.copy(
                                    isSending = false,
                                    streamPhase = null,
                                    streamingPartialText = "",
                                    error = result.exception.message ?: "请求失败",
                                )
                            }
                        }
                        is ApiResult.NetworkError -> {
                            _uiState.update {
                                it.copy(
                                    isSending = false,
                                    streamPhase = null,
                                    streamingPartialText = "",
                                    error = result.exception.message ?: "网络请求失败",
                                )
                            }
                        }
                        is ApiResult.UnknownError -> {
                            _uiState.update {
                                it.copy(
                                    isSending = false,
                                    streamPhase = null,
                                    streamingPartialText = "",
                                    error = result.throwable.message ?: "未知错误",
                                )
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    _uiState.update {
                        it.copy(
                            isSending = false,
                            streamPhase = null,
                            streamingPartialText = "",
                            error = e.message ?: "未知错误",
                        )
                    }
                }
            }
    }

    private suspend fun loadFollowUpDeepReadSnippet(
        accountId: Int,
        question: String,
        previousCitations: List<GlobalAiCitedArticle>,
    ): Pair<String?, Int> {
        val targets = matchFollowUpArticlesForDeepRead(question, previousCitations)
        if (targets.isEmpty()) return null to 0
        val loaded =
            targets.mapNotNull { cited ->
                val fullFromCache =
                    readerCacheHelper.readFullContent(cited.articleId, accountId).getOrNull()
                val articleWithFeed = articleDao.queryById(cited.articleId)
                val fullText =
                    fullFromCache?.takeIf { it.isNotBlank() }
                        ?: articleWithFeed?.article?.rawDescription?.takeIf { it.isNotBlank() }
                        ?: articleWithFeed?.article?.shortDescription?.takeIf { it.isNotBlank() }
                        ?: return@mapNotNull null
                cited to fullText
            }
        val snippet = buildDeepReadFullTextSnippet(loaded)
        return snippet to if (snippet != null) loaded.size else 0
    }

    private suspend fun retrieveCandidateArticles(
        accountId: Int,
        scope: GlobalAiScope,
        groupId: String?,
        question: String,
        maxArticles: Int,
        autoExpandScope: Boolean,
    ): RetrievalOutcome {
        val sinceDate =
            when (scope) {
                GlobalAiScope.TODAY -> resolveSearchSinceDate(SearchTimeRange.TODAY)
                GlobalAiScope.LAST_7_DAYS -> resolveSearchSinceDate(SearchTimeRange.LAST_7_DAYS)
                GlobalAiScope.UNREAD -> resolveSearchSinceDate(SearchTimeRange.LAST_7_DAYS)
                GlobalAiScope.STARRED -> null
                GlobalAiScope.HIGH_VALUE -> resolveSearchSinceDate(SearchTimeRange.LAST_30_DAYS)
            }
        val onlyUnread = scope == GlobalAiScope.UNREAD
        val onlyStarred = scope == GlobalAiScope.STARRED
        val minValueScore = if (scope == GlobalAiScope.HIGH_VALUE) 4 else null

        val merged = LinkedHashMap<String, ArticleWithFeed>()
        val keywords = extractSearchKeywordsFromQuestion(question)
        val perKeywordLimit = (maxArticles / 2).coerceIn(20, 80)

        for (keyword in keywords) {
            if (merged.size >= maxArticles) break
            val hits =
                articleDao.searchArticlesAdvanced(
                    accountId = accountId,
                    query = keyword,
                    groupId = groupId,
                    onlyUnread = onlyUnread,
                    onlyStarred = onlyStarred,
                    minValueScore = minValueScore,
                    sinceDate = sinceDate,
                    sortByValueScore = true,
                    limit = perKeywordLimit,
                )
            hits.forEach { item ->
                if (merged.size < maxArticles) {
                    merged.putIfAbsent(item.article.id, item)
                }
            }
        }

        // Auto-expand scope when keyword query finds too few matches in narrow scope
        var autoExpanded = false
        if (autoExpandScope && keywords.isNotEmpty() && merged.size < 3) {
            for (keyword in keywords) {
                if (merged.size >= maxArticles) break
                val expandedHits =
                    articleDao.searchArticlesAdvanced(
                        accountId = accountId,
                        query = keyword,
                        groupId = groupId,
                        onlyUnread = false,
                        onlyStarred = onlyStarred,
                        minValueScore = null,
                        sinceDate = null,
                        sortByValueScore = true,
                        limit = perKeywordLimit,
                    )
                expandedHits.forEach { item ->
                    if (merged.size < maxArticles) {
                        val existed = merged.putIfAbsent(item.article.id, item) != null
                        if (!existed) autoExpanded = true
                    }
                }
            }
        }

        if (merged.size < maxArticles && (!autoExpanded || merged.size < 8)) {
            val fetchLimit =
                if (scope == GlobalAiScope.LAST_7_DAYS) {
                    (maxArticles * 5).coerceIn(350, 1000)
                } else {
                    maxArticles
                }
            val topInScope =
                articleDao.searchArticlesAdvanced(
                    accountId = accountId,
                    query = null,
                    groupId = groupId,
                    onlyUnread = onlyUnread,
                    onlyStarred = onlyStarred,
                    minValueScore = minValueScore,
                    sinceDate = sinceDate,
                    sortByValueScore = true,
                    limit = fetchLimit,
                )
            val candidates =
                if (scope == GlobalAiScope.LAST_7_DAYS) {
                    selectBalancedCandidatesAcrossDays(
                        articles = topInScope,
                        maxCount = maxArticles,
                    )
                } else {
                    topInScope
                }
            candidates.forEach { item ->
                if (merged.size < maxArticles) {
                    merged.putIfAbsent(item.article.id, item)
                }
            }
        }

        return RetrievalOutcome(
            articles = merged.values.toList(),
            autoExpanded = autoExpanded,
        )
    }
}
