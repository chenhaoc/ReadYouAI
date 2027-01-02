package me.ash.reader.domain.repository

import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeout
import me.ash.reader.infrastructure.android.AiUsageFeature
import me.ash.reader.infrastructure.android.AiUsageStatsStore
import me.ash.reader.infrastructure.android.estimateTokensFromText
import me.ash.reader.infrastructure.android.resolveLlmUsageProvider
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.ChatCompletionResponse
import me.ash.reader.infrastructure.net.openai.ChatThinkingConfig
import me.ash.reader.infrastructure.net.openai.OpenAiApiService
import me.ash.reader.infrastructure.net.openai.ChatCompletionRequest
import me.ash.reader.infrastructure.net.openai.ChatMessage
import me.ash.reader.infrastructure.net.openai.Usage
import me.ash.reader.infrastructure.net.openai.resolveDisabledEnableThinking
import me.ash.reader.infrastructure.net.openai.resolveDisabledThinkingConfig
import me.ash.reader.infrastructure.net.openai.stripThinkTags
import me.ash.reader.ui.page.home.reading.extractAiSummaryPlainText
import me.ash.reader.ui.page.home.reading.parseAiSummaryWithValueScore
import me.ash.reader.ui.page.home.reading.resolveAiValueScoreCriteria
import retrofit2.Response
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiSummaryRepository {
    private val usageStatsStore: AiUsageStatsStore?

    @Inject
    constructor(usageStatsStore: AiUsageStatsStore) {
        this.usageStatsStore = usageStatsStore
    }

    constructor() {
        this.usageStatsStore = null
    }

    suspend fun recommendCommuteBriefArticles(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        targetDurationMinutes: Int,
        candidates: List<CommuteBriefRecommendationCandidate>,
    ): ApiResult<List<String>> {
        return try {
            val service = OpenAiApiService.getInstance(
                baseUrl = baseUrl,
                apiKey = apiKey,
                timeoutSeconds = COMMUTE_BRIEF_RECOMMENDATION_TIMEOUT_SECONDS,
                callTimeoutSeconds = COMMUTE_BRIEF_RECOMMENDATION_TIMEOUT_SECONDS,
            )
            val initialRequest = ChatCompletionRequest(
                model = model,
                messages = buildCommuteBriefRecommendationMessages(
                    prompt = prompt,
                    targetDurationMinutes = targetDurationMinutes,
                    candidates = candidates,
                ),
                temperature = 0.2,
                maxTokens = 1200,
                thinking = resolveDisabledThinkingConfig(baseUrl),
                enableThinking = resolveDisabledEnableThinking(baseUrl),
            )
            val (response, _, _) =
                withTimeout(COMMUTE_BRIEF_RECOMMENDATION_TIMEOUT_SECONDS * 1000L) {
                    executeWithThinkingFallback(
                        initialRequest = initialRequest,
                        operationName = "Commute brief recommendation",
                        callApi = { request -> service.createChatCompletion(request) },
                    )
                }
            if (response.isSuccessful && response.body() != null) {
                val body = response.body()!!
                val content = body.choices.firstOrNull()?.message?.content.orEmpty()
                recordUsage(
                    feature = AiUsageFeature.COMMUTE_BRIEF,
                    baseUrl = baseUrl,
                    model = model,
                    messages = initialRequest.messages,
                    outputText = content,
                    usage = body.usage,
                )
                val articleIds = parseRecommendedArticleIds(content)
                if (articleIds.isNotEmpty()) {
                    ApiResult.Success(articleIds)
                } else {
                    ApiResult.BizError(Exception("No recommended article ids returned from API"))
                }
            } else {
                val errorMsg =
                    response.errorBody()?.string()?.takeIf { it.isNotBlank() }
                        ?: "HTTP ${response.code()}"
                ApiResult.BizError(Exception(errorMsg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiResult.NetworkError(e)
        }
    }

    suspend fun fetchAvailableModels(
        baseUrl: String,
        apiKey: String
    ): ApiResult<List<String>> {
        return try {
            val service = OpenAiApiService.getInstance(baseUrl, apiKey)
            val response = service.getModels()

            if (response.isSuccessful && response.body() != null) {
                val modelIds = response.body()!!.data.map { it.id }
                ApiResult.Success(modelIds)
            } else {
                val errorMsg = response.errorBody()?.string() ?: "Unknown error"
                ApiResult.BizError(Exception(errorMsg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiResult.NetworkError(e)
        }
    }

    suspend fun testAiServiceConnection(
        baseUrl: String,
        apiKey: String,
        model: String,
    ): ApiResult<Unit> {
        return try {
            val service = OpenAiApiService.getInstance(
                baseUrl = baseUrl,
                apiKey = apiKey,
                timeoutSeconds = AI_CONNECTION_TEST_TIMEOUT_SECONDS,
                callTimeoutSeconds = AI_CONNECTION_TEST_TIMEOUT_SECONDS,
            )
            val thinkingConfig = resolveDisabledThinkingConfig(baseUrl)
            val enableThinking = resolveDisabledEnableThinking(baseUrl)
            var request = ChatCompletionRequest(
                model = model,
                messages = listOf(ChatMessage(role = "user", content = "Reply with OK only.")),
                temperature = 0.0,
                maxTokens = 8,
                thinking = thinkingConfig,
                enableThinking = enableThinking,
            )
            var response =
                withTimeout(AI_CONNECTION_TEST_TIMEOUT_SECONDS * 1000L) {
                    service.createChatCompletion(request)
                }
            if (
                !response.isSuccessful &&
                    response.code() in setOf(400, 422) &&
                    (thinkingConfig != null || enableThinking != null)
            ) {
                response.errorBody()?.close()
                request = request.copy(thinking = null, enableThinking = null)
                response =
                    withTimeout(AI_CONNECTION_TEST_TIMEOUT_SECONDS * 1000L) {
                        service.createChatCompletion(request)
                    }
            }
            if (response.isSuccessful && response.body() != null) {
                val content = response.body()!!.choices.firstOrNull()?.message?.content.orEmpty()
                if (content.isNotBlank()) {
                    ApiResult.Success(Unit)
                } else {
                    ApiResult.BizError(Exception("No content returned from API"))
                }
            } else {
                val errorMsg = response.errorBody()?.string() ?: "Unknown error"
                ApiResult.BizError(Exception(errorMsg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiResult.NetworkError(e)
        }
    }

    suspend fun summarizeArticle(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        articleContent: String
    ): ApiResult<String> =
        when (
            val result =
                summarizeArticleWithMetadata(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = model,
                    prompt = prompt,
                    articleContent = articleContent,
                )
        ) {
            is ApiResult.Success -> ApiResult.Success(result.data.summary)
            is ApiResult.BizError -> result
            is ApiResult.NetworkError -> result
            is ApiResult.UnknownError -> result
        }

    suspend fun summarizeArticleWithMetadata(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        articleContent: String,
        enableValueScore: Boolean = false,
        valueScoreCriteria: String = "",
    ): ApiResult<AiSummaryResponse> {
        return try {
            val service =
                OpenAiApiService.getInstance(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    timeoutSeconds = SUMMARY_TIMEOUT_SECONDS,
                    callTimeoutSeconds = SUMMARY_TIMEOUT_SECONDS,
                    connectTimeoutSeconds = 15L,
                    retryOnConnectionFailure = false,
                )
            val messages =
                buildSummaryMessages(
                    prompt = prompt,
                    articleContent = articleContent,
                    enableValueScore = enableValueScore,
                    valueScoreCriteria = valueScoreCriteria,
                )

            val initialRequest = ChatCompletionRequest(
                model = model,
                messages = messages,
                temperature = 0.3,
                maxTokens = 2000,
                thinking = resolveDisabledThinkingConfig(baseUrl),
                enableThinking = resolveDisabledEnableThinking(baseUrl),
            )

            val (initialResponse, effectiveThinking, effectiveEnableThinking) =
                executeWithThinkingFallback(
                    initialRequest = initialRequest,
                    operationName = "Summary request",
                    callApi = { request -> service.createChatCompletion(request) },
                )

            if (initialResponse.isSuccessful && initialResponse.body() != null) {
                var body = initialResponse.body()!!
                var choice = body.choices.firstOrNull()
                if (choice == null) {
                    return ApiResult.BizError(Exception("No choices returned from API"))
                }
                var summary = choice.message.content.orEmpty()
                val reasoningContent: String? = choice.message.reasoningContent
                var finishReason = choice.finishReason
                recordUsage(
                    feature = AiUsageFeature.SUMMARY,
                    baseUrl = baseUrl,
                    model = model,
                    messages = messages,
                    outputText = summary.ifBlank { reasoningContent.orEmpty() },
                    usage = body.usage,
                )
                if (
                    summary.isBlank() &&
                        (finishReason.equals("length", ignoreCase = true) ||
                            !reasoningContent.isNullOrBlank())
                ) {
                    Timber.tag(TAG).w(
                        "Summary returned blank content (finish_reason=%s, reasoning_len=%d); retrying without max_tokens",
                        finishReason,
                        reasoningContent?.length ?: 0,
                    )
                    val retryResponse =
                        service.createChatCompletion(
                            initialRequest.copy(
                                maxTokens = null,
                                thinking = effectiveThinking,
                                enableThinking = effectiveEnableThinking,
                            )
                        )
                    if (!retryResponse.isSuccessful || retryResponse.body() == null) {
                        val errorMsg =
                            retryResponse.errorBody()?.string()?.takeIf { it.isNotBlank() }
                                ?: "HTTP ${retryResponse.code()}"
                        return ApiResult.BizError(Exception(errorMsg))
                    }
                    body = retryResponse.body()!!
                    choice = body.choices.firstOrNull()
                    if (choice == null) {
                        return ApiResult.BizError(Exception("No choices returned from API"))
                    }
                    summary = choice.message.content.orEmpty()
                    finishReason = choice.finishReason
                    recordUsage(
                        feature = AiUsageFeature.SUMMARY,
                        baseUrl = baseUrl,
                        model = model,
                        messages = messages,
                        outputText = summary,
                        usage = body.usage,
                    )
                }
                when (val validation = validateSummaryContent(summary)) {
                    is ApiResult.Success -> {
                        val parsed =
                            if (enableValueScore) {
                                parseAiSummaryWithValueScore(validation.data)
                            } else {
                                null
                            }
                        ApiResult.Success(
                            AiSummaryResponse(
                                summary = parsed?.summary ?: validation.data,
                                providerRequestId = body.id,
                                valueScore = parsed?.valueScore,
                                valueReason = parsed?.valueReason,
                            )
                        )
                    }
                    is ApiResult.BizError -> validation
                    is ApiResult.NetworkError -> validation
                    is ApiResult.UnknownError -> validation
                }
            } else {
                val errorMsg =
                    initialResponse.errorBody()?.string()?.takeIf { it.isNotBlank() }
                        ?: "HTTP ${initialResponse.code()}"
                ApiResult.BizError(Exception(errorMsg))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiResult.NetworkError(e)
        }
    }

    internal fun validateSummaryContent(content: String): ApiResult<String> {
        val cleaned =
            if (content.contains("<think", ignoreCase = true)) {
                stripThinkTags(content)
            } else {
                content
            }
        return if (cleaned.isBlank()) {
            ApiResult.BizError(Exception("Empty summary returned from API"))
        } else {
            ApiResult.Success(cleaned)
        }
    }

    private suspend fun executeWithThinkingFallback(
        initialRequest: ChatCompletionRequest,
        operationName: String,
        callApi: suspend (ChatCompletionRequest) -> Response<ChatCompletionResponse>,
    ): Triple<Response<ChatCompletionResponse>, ChatThinkingConfig?, Boolean?> {
        var effectiveThinking = initialRequest.thinking
        var effectiveEnableThinking = initialRequest.enableThinking
        var response = callApi(initialRequest)
        if (
            !response.isSuccessful &&
                response.code() in THINKING_UNSUPPORTED_HTTP_CODES &&
                (effectiveThinking != null || effectiveEnableThinking != null)
        ) {
            Timber.tag(TAG).w(
                "%s returned HTTP %d with thinking disabled; retrying without thinking params",
                operationName,
                response.code(),
            )
            effectiveThinking = null
            effectiveEnableThinking = null
            response =
                callApi(
                    initialRequest.copy(
                        thinking = null,
                        enableThinking = null,
                    )
                )
        }
        return Triple(response, effectiveThinking, effectiveEnableThinking)
    }

    internal fun buildSummaryMessages(
        prompt: String,
        articleContent: String,
        enableValueScore: Boolean = false,
        valueScoreCriteria: String = "",
    ): List<ChatMessage> {
        val normalizedArticle =
            extractAiSummaryPlainText(articleContent).ifBlank { articleContent.trim() }
        return listOf(
            ChatMessage(
                role = "system",
                content =
                    buildString {
                        appendLine(prompt.trim())
                        appendLine()
                        appendLine("基本约束：")
                        appendLine("- 严格遵守上面的摘要要求（尤其是字数、篇幅、分段、格式和语言要求）")
                        appendLine("- 只输出摘要正文，不要添加“以下是摘要”等寒暄、前言或结尾说明")
                        appendLine("- 如果原文信息不足，只基于已有内容总结，不要编造")
                        if (enableValueScore) {
                            appendLine()
                            appendLine("价值评分要求：")
                            appendLine("请在摘要正文的最后，另起两行严格按以下格式附加文章阅读价值评分（1 到 5 的整数）与一句简短理由（不超过 25 字）：")
                            appendLine("[[VALUE_SCORE: 4]]")
                            appendLine("[[VALUE_REASON: 一句话说明核心价值或降权原因]]")
                            appendLine("用户的关注主题与评分标准如下：")
                            appendLine(resolveAiValueScoreCriteria(valueScoreCriteria))
                        }
                    }.trim(),
            ),
            ChatMessage(role = "user", content = normalizedArticle),
        )
    }

    internal fun buildConnectionTestThinkingConfig(baseUrl: String): ChatThinkingConfig? =
        if (baseUrl.trim().contains("api.deepseek.com", ignoreCase = true)) {
            ChatThinkingConfig(type = "disabled")
        } else {
            null
        }

    internal fun buildCommuteBriefRecommendationMessages(
        prompt: String,
        targetDurationMinutes: Int,
        candidates: List<CommuteBriefRecommendationCandidate>,
    ): List<ChatMessage> =
        listOf(
            ChatMessage(
                role = "system",
                content =
                    buildString {
                        appendLine(prompt)
                        appendLine()
                        appendLine("补充要求：")
                        appendLine("- 目标总时长约 ${targetDurationMinutes} 分钟")
                        appendLine("- 只输出 JSON，不要 Markdown，不要解释")
                        appendLine("- JSON 格式必须是：{\"articleIds\":[\"id1\",\"id2\"]}")
                        appendLine("- articleIds 按推荐收听顺序排列，只能使用候选中已有 id")
                    }.trim(),
            ),
            ChatMessage(
                role = "user",
                content = candidates.joinToString(separator = "\n\n") { it.toPromptBlock() },
            ),
        )

    internal fun parseRecommendedArticleIds(content: String): List<String> {
        val stripped =
            if (content.contains("<think", ignoreCase = true)) {
                stripThinkTags(content)
            } else {
                content
            }
        val cleaned = stripped.trim().removeSurrounding("```json", "```").removeSurrounding("```", "```").trim()
        return runCatching {
            val root = JsonParser.parseString(cleaned).asJsonObject
            root.getAsJsonArray("articleIds")
                ?.mapNotNull { it.asString.takeIf(String::isNotBlank) }
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun recordUsage(
        feature: AiUsageFeature,
        baseUrl: String = "",
        model: String,
        messages: List<ChatMessage>,
        outputText: String,
        usage: Usage?,
    ) {
        val store = usageStatsStore ?: return
        val provider = resolveLlmUsageProvider(baseUrl)
        val estPrompt = estimateTokensFromText(messages.joinToString("\n") { it.content })
        val estCompletion = estimateTokensFromText(outputText)
        when {
            usage != null && (usage.promptTokens > 0 || usage.completionTokens > 0) -> {
                store.recordLlmUsage(
                    feature = feature,
                    model = model,
                    promptTokens = usage.promptTokens,
                    completionTokens = usage.completionTokens,
                    isEstimated = false,
                    provider = provider,
                )
            }
            usage != null && usage.totalTokens > 0 -> {
                val p = estPrompt.coerceAtMost(usage.totalTokens)
                val c = (usage.totalTokens - p).coerceAtLeast(0)
                store.recordLlmUsage(
                    feature = feature,
                    model = model,
                    promptTokens = p,
                    completionTokens = c,
                    isEstimated = true,
                    provider = provider,
                )
            }
            else -> {
                store.recordLlmUsage(
                    feature = feature,
                    model = model,
                    promptTokens = estPrompt,
                    completionTokens = estCompletion,
                    isEstimated = true,
                    provider = provider,
                )
            }
        }
    }

    private fun CommuteBriefRecommendationCandidate.toPromptBlock(): String =
        buildString {
            appendLine("id: $articleId")
            appendLine("title: $title")
            appendLine("source: $feedName")
            appendLine("publishedAt: $publishedAt")
            appendLine("estimatedDurationMinutes: $estimatedDurationMinutes")
            appendLine("summary: ${summary.take(MAX_RECOMMENDATION_SUMMARY_CHARS)}")
        }.trim()
}

data class CommuteBriefRecommendationCandidate(
    val articleId: String,
    val title: String,
    val feedName: String,
    val publishedAt: String,
    val summary: String,
    val estimatedDurationMinutes: Int,
)

data class AiSummaryResponse(
    val summary: String,
    val providerRequestId: String?,
    val valueScore: Int? = null,
    val valueReason: String? = null,
)

private const val TAG = "AiSummaryRepo"
private val THINKING_UNSUPPORTED_HTTP_CODES = setOf(400, 422)
private const val MAX_RECOMMENDATION_SUMMARY_CHARS = 800
private const val COMMUTE_BRIEF_RECOMMENDATION_TIMEOUT_SECONDS = 60L
private const val AI_CONNECTION_TEST_TIMEOUT_SECONDS = 15L
private const val SUMMARY_TIMEOUT_SECONDS = 120L
