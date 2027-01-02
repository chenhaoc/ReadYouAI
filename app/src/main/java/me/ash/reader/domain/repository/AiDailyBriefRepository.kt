package me.ash.reader.domain.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import me.ash.reader.infrastructure.android.AiUsageFeature
import me.ash.reader.infrastructure.android.AiUsageStatsStore
import me.ash.reader.infrastructure.android.estimateTokensFromText
import me.ash.reader.infrastructure.android.resolveLlmUsageProvider
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.ChatCompletionRequest
import me.ash.reader.infrastructure.net.openai.ChatCompletionResponse
import me.ash.reader.infrastructure.net.openai.ChatMessage
import me.ash.reader.infrastructure.net.openai.ChatResponseFormat
import me.ash.reader.infrastructure.net.openai.OpenAiApiService
import me.ash.reader.infrastructure.net.openai.resolveDisabledEnableThinking
import me.ash.reader.infrastructure.net.openai.resolveDisabledThinkingConfig
import retrofit2.Response
import timber.log.Timber

private const val TAG = "AiDailyBriefRepo"
private const val DAILY_BRIEF_TIMEOUT_SECONDS = 120L
private const val DAILY_BRIEF_FALLBACK_MAX_TOKENS = 8192
private val PARAMETER_REJECTED_HTTP_CODES = setOf(400, 422)

@Singleton
class AiDailyBriefRepository {
    private val usageStatsStore: AiUsageStatsStore?

    @Inject
    constructor(usageStatsStore: AiUsageStatsStore) {
        this.usageStatsStore = usageStatsStore
    }

    constructor() {
        this.usageStatsStore = null
    }

    suspend fun generateDailyBrief(
        baseUrl: String,
        apiKey: String,
        model: String,
        dateLabel: String,
        scopeLabel: String,
        candidates: List<DailyBriefCandidate>,
        prompt: String = "",
    ): ApiResult<ParsedDailyBrief> {
        return try {
            val service =
                OpenAiApiService.getInstance(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    timeoutSeconds = DAILY_BRIEF_TIMEOUT_SECONDS,
                    callTimeoutSeconds = DAILY_BRIEF_TIMEOUT_SECONDS,
                    connectTimeoutSeconds = 15L,
                    retryOnConnectionFailure = false,
                )
            val messages =
                buildDailyBriefMessages(
                    dateLabel = dateLabel,
                    scopeLabel = scopeLabel,
                    candidates = candidates,
                    customPrompt = prompt,
                )
            executeDailyBriefCompletion(
                baseUrl = baseUrl,
                model = model,
                messages = messages,
                candidates = candidates,
                callApi = { request ->
                    withTimeout((DAILY_BRIEF_TIMEOUT_SECONDS + 5L) * 1000L) {
                        service.createChatCompletion(request)
                    }
                },
            )
        } catch (e: TimeoutCancellationException) {
            ApiResult.NetworkError(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiResult.NetworkError(e)
        }
    }

    internal suspend fun executeDailyBriefCompletion(
        baseUrl: String,
        model: String,
        messages: List<ChatMessage>,
        candidates: List<DailyBriefCandidate>,
        callApi: suspend (ChatCompletionRequest) -> Response<ChatCompletionResponse>,
    ): ApiResult<ParsedDailyBrief> {
        var effectiveThinking = resolveDisabledThinkingConfig(baseUrl)
        var effectiveEnableThinking = resolveDisabledEnableThinking(baseUrl)
        var effectiveMaxTokens: Int? = null
        var effectiveResponseFormat: ChatResponseFormat? =
            if (messages.any { it.content.contains("json", ignoreCase = true) }) {
                ChatResponseFormat(type = "json_object")
            } else {
                null
            }
        val initialRequest =
            ChatCompletionRequest(
                model = model,
                messages = messages,
                temperature = 0.3,
                maxTokens = null,
                thinking = effectiveThinking,
                enableThinking = effectiveEnableThinking,
                responseFormat = effectiveResponseFormat,
            )
        var response = callApi(initialRequest)
        var lastErrorBody: String? = null
        repeat(3) {
            if (response.isSuccessful || response.code() !in PARAMETER_REJECTED_HTTP_CODES) {
                return@repeat
            }
            val errorBody = response.errorBody()?.string()?.takeIf { it.isNotBlank() }
            lastErrorBody = errorBody
            val mentionsResponseFormat =
                errorBody != null &&
                    (
                        errorBody.contains("response_format", ignoreCase = true) ||
                            errorBody.contains("json_object", ignoreCase = true)
                    )
            val mentionsMaxTokens =
                errorBody != null && errorBody.contains("max_tokens", ignoreCase = true)

            val shouldRetry =
                when {
                    mentionsResponseFormat && effectiveResponseFormat != null -> {
                        Timber.tag(TAG).w(
                            "Daily brief returned HTTP %d rejecting response_format; retrying without response_format",
                            response.code(),
                        )
                        effectiveResponseFormat = null
                        true
                    }
                    mentionsMaxTokens && effectiveMaxTokens == null -> {
                        Timber.tag(TAG).w(
                            "Daily brief returned HTTP %d requiring max_tokens; retrying with max_tokens=%d",
                            response.code(),
                            DAILY_BRIEF_FALLBACK_MAX_TOKENS,
                        )
                        effectiveMaxTokens = DAILY_BRIEF_FALLBACK_MAX_TOKENS
                        true
                    }
                    effectiveThinking != null || effectiveEnableThinking != null -> {
                        Timber.tag(TAG).w(
                            "Daily brief returned HTTP %d with thinking disabled; retrying without thinking params",
                            response.code(),
                        )
                        effectiveThinking = null
                        effectiveEnableThinking = null
                        true
                    }
                    effectiveResponseFormat != null -> {
                        Timber.tag(TAG).w(
                            "Daily brief returned HTTP %d with response_format=json_object; retrying without response_format",
                            response.code(),
                        )
                        effectiveResponseFormat = null
                        true
                    }
                    effectiveMaxTokens == null -> {
                        Timber.tag(TAG).w(
                            "Daily brief returned HTTP %d without max_tokens; retrying with max_tokens=%d",
                            response.code(),
                            DAILY_BRIEF_FALLBACK_MAX_TOKENS,
                        )
                        effectiveMaxTokens = DAILY_BRIEF_FALLBACK_MAX_TOKENS
                        true
                    }
                    else -> false
                }
            if (!shouldRetry) return@repeat
            lastErrorBody = null
            response =
                callApi(
                    initialRequest.copy(
                        maxTokens = effectiveMaxTokens,
                        thinking = effectiveThinking,
                        enableThinking = effectiveEnableThinking,
                        responseFormat = effectiveResponseFormat,
                    )
                )
        }
        if (!response.isSuccessful || response.body() == null) {
            val errorMsg =
                lastErrorBody
                    ?: response.errorBody()?.string()?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${response.code()}"
            return ApiResult.BizError(Exception(errorMsg))
        }

        val body = response.body()!!
        val choice = body.choices.firstOrNull()
        val content = choice?.message?.content.orEmpty()
        val reasoningContent: String? = choice?.message?.reasoningContent
        val finishReason = choice?.finishReason
        val usage = body.usage
        usageStatsStore?.let { store ->
            val provider = resolveLlmUsageProvider(baseUrl)
            val estPrompt = estimateTokensFromText(messages.joinToString("\n") { it.content })
            val estCompletion = estimateTokensFromText(content.ifBlank { reasoningContent.orEmpty() })
            when {
                usage != null && (usage.promptTokens > 0 || usage.completionTokens > 0) -> {
                    store.recordLlmUsage(
                        feature = AiUsageFeature.DAILY_BRIEF,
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
                        feature = AiUsageFeature.DAILY_BRIEF,
                        model = model,
                        promptTokens = p,
                        completionTokens = c,
                        isEstimated = true,
                        provider = provider,
                    )
                }
                else -> {
                    store.recordLlmUsage(
                        feature = AiUsageFeature.DAILY_BRIEF,
                        model = model,
                        promptTokens = estPrompt,
                        completionTokens = estCompletion,
                        isEstimated = true,
                        provider = provider,
                    )
                }
            }
        }
        if (content.isBlank()) {
            Timber.tag(TAG).w(
                "Daily brief returned blank content (finish_reason=%s, reasoning_len=%d, max_tokens=%s)",
                finishReason,
                reasoningContent?.length ?: 0,
                effectiveMaxTokens,
            )
        }

        val parsed = parseDailyBriefResponse(content, candidates)
        if (!parsed.rawFallbackMarkdown.isNullOrBlank()) {
            Timber.tag(TAG).w(
                "Daily brief fell back to raw text (finish_reason=%s, len=%d, preview=%s)",
                finishReason,
                content.length,
                content.replace(Regex("\\s+"), " ").take(160),
            )
        }
        return if (
            parsed.topics.isNotEmpty() ||
                parsed.headline.isNotBlank() ||
                !parsed.rawFallbackMarkdown.isNullOrBlank()
        ) {
            ApiResult.Success(parsed)
        } else {
            val message =
                if (!finishReason.isNullOrBlank()) {
                    "Empty daily brief returned from API (finish_reason=$finishReason)"
                } else {
                    "Empty daily brief returned from API"
                }
            ApiResult.BizError(Exception(message))
        }
    }
}
