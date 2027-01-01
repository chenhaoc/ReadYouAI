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
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.domain.model.article.ArticleWithFeed
import me.ash.reader.domain.repository.AiChatRepository
import me.ash.reader.domain.repository.AiChatStreamPhase
import me.ash.reader.domain.repository.ArticleDao
import me.ash.reader.domain.service.AccountService
import me.ash.reader.infrastructure.android.GlobalAiAssistantPrefs
import me.ash.reader.infrastructure.android.GlobalAiAssistantStore
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.SettingsProvider
import me.ash.reader.infrastructure.preference.resolveAiConfig
import me.ash.reader.ui.page.home.search.SearchTimeRange
import me.ash.reader.ui.page.home.search.resolveSearchSinceDate

data class GlobalAiAssistantUiState(
    val activeSession: GlobalAiSession? = null,
    val sessions: List<GlobalAiSession> = emptyList(),
    val scope: GlobalAiScope = GlobalAiScope.TODAY,
    val input: String = "",
    val webSearchEnabled: Boolean = false,
    val thinkingEnabled: Boolean = false,
    val maxContextArticles: Int = DEFAULT_GLOBAL_AI_MAX_ARTICLES,
    val isSending: Boolean = false,
    val streamPhase: AiChatStreamPhase? = null,
    val streamingPartialText: String = "",
    val retrievedArticleCount: Int = 0,
    val error: String? = null,
) {
    val messages: List<GlobalAiMessage>
        get() = activeSession?.messages.orEmpty()
}

@HiltViewModel
class GlobalAiAssistantViewModel
@Inject
constructor(
    private val accountService: AccountService,
    private val articleDao: ArticleDao,
    private val aiChatRepository: AiChatRepository,
    private val store: GlobalAiAssistantStore,
    private val settingsProvider: SettingsProvider,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(GlobalAiAssistantUiState())
    val uiState: StateFlow<GlobalAiAssistantUiState> = _uiState.asStateFlow()

    private var sendJob: Job? = null

    init {
        loadSessions()
    }

    private fun loadSessions() {
        viewModelScope.launch(ioDispatcher) {
            val accountId = accountService.getCurrentAccountId()
            val prefs = store.loadPrefs()
            val sessions = store.loadSessions(accountId)
            _uiState.update { state ->
                val active = state.activeSession ?: sessions.firstOrNull()
                state.copy(
                    sessions = sessions,
                    activeSession = active,
                    scope = active?.scope ?: prefs.scope,
                    webSearchEnabled = prefs.webSearchEnabled,
                    thinkingEnabled = prefs.thinkingEnabled,
                    maxContextArticles = prefs.maxContextArticles,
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

    private fun persistPrefs() {
        val current = _uiState.value
        val prefs =
            GlobalAiAssistantPrefs(
                scope = current.scope,
                webSearchEnabled = current.webSearchEnabled,
                thinkingEnabled = current.thinkingEnabled,
                maxContextArticles = current.maxContextArticles,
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
                error = null,
            )
        }
    }

    fun selectSession(sessionId: String) {
        sendJob?.cancel()
        sendJob = null
        _uiState.update { state ->
            val target = state.sessions.firstOrNull { it.id == sessionId } ?: return@update state
            state.copy(
                activeSession = target,
                scope = target.scope,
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

    fun sendQuestion(
        questionOverride: String? = null,
        scopeLabel: String,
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
        val userMsg =
            GlobalAiMessage(
                id = UUID.randomUUID().toString(),
                isUser = true,
                content = question,
                createdAtMillis = now,
            )
        val priorMessages = snapshot.activeSession?.messages.orEmpty()
        val baseSession =
            snapshot.activeSession?.copy(
                scope = snapshot.scope,
                updatedAtMillis = now,
                messages = priorMessages + userMsg,
            )
                ?: GlobalAiSession(
                    id = UUID.randomUUID().toString(),
                    accountId = accountId,
                    title = question.take(28),
                    scope = snapshot.scope,
                    updatedAtMillis = now,
                    messages = listOf(userMsg),
                )

        _uiState.update {
            it.copy(
                activeSession = baseSession,
                input = if (questionOverride == null) "" else it.input,
                isSending = true,
                streamPhase = AiChatStreamPhase.Connecting,
                streamingPartialText = "",
                error = null,
            )
        }

        sendJob =
            viewModelScope.launch(ioDispatcher) {
                try {
                    val savedAfterUser = store.upsertSession(baseSession)
                    _uiState.update { it.copy(sessions = savedAfterUser) }

                    val maxArticles = snapshot.maxContextArticles
                    val retrieved =
                        retrieveCandidateArticles(
                            accountId = accountId,
                            scope = snapshot.scope,
                            question = question,
                            maxArticles = maxArticles,
                        )
                    val (articleContext, contextCitations) =
                        buildGlobalAiArticleContext(
                            scopeLabel = scopeLabel,
                            articles = retrieved,
                            maxArticles = maxArticles,
                        )
                    _uiState.update { it.copy(retrievedArticleCount = contextCitations.size) }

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
                            articleTitle = "ReadYouAI 本地文章库（$scopeLabel）",
                            feedName = "全局 AI 助手",
                            articleLink = null,
                            articleContent = articleContext,
                            includeFullContent = true,
                            selectedSnippet = null,
                            history = historyMessages,
                            userQuestion = question,
                            webSearchEnabled = snapshot.webSearchEnabled,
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
                            val citedIndices =
                                extractCitedArticleIndices(replyContent, contextCitations.size)
                            val citedArticles =
                                citedIndices.mapNotNull { idx ->
                                    contextCitations.firstOrNull { it.index == idx }
                                }
                            val assistantMsg =
                                GlobalAiMessage(
                                    id = UUID.randomUUID().toString(),
                                    isUser = false,
                                    content = replyContent,
                                    createdAtMillis = System.currentTimeMillis(),
                                    citedArticles = citedArticles,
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

    private suspend fun retrieveCandidateArticles(
        accountId: Int,
        scope: GlobalAiScope,
        question: String,
        maxArticles: Int,
    ): List<ArticleWithFeed> {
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

        if (merged.size < maxArticles) {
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

        return merged.values.toList()
    }
}
