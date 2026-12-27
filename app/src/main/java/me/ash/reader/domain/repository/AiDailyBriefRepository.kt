package me.ash.reader.domain.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.ChatCompletionRequest
import me.ash.reader.infrastructure.net.openai.ChatCompletionResponse
import me.ash.reader.infrastructure.net.openai.ChatMessage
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
class AiDailyBriefRepository @Inject constructor() {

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
        val initialRequest =
            ChatCompletionRequest(
                model = model,
                messages = messages,
                temperature = 0.3,
                maxTokens = null,
                thinking = effectiveThinking,
                enableThinking = effectiveEnableThinking,
            )
        var response = callApi(initialRequest)
        if (
            !response.isSuccessful &&
                response.code() in PARAMETER_REJECTED_HTTP_CODES &&
                (effectiveThinking != null || effectiveEnableThinking != null)
        ) {
            Timber.tag(TAG).w(
                "Daily brief returned HTTP %d with thinking disabled; retrying without thinking params",
                response.code(),
            )
            effectiveThinking = null
            effectiveEnableThinking = null
            response =
                callApi(
                    initialRequest.copy(
                        maxTokens = effectiveMaxTokens,
                        thinking = null,
                        enableThinking = null,
                    )
                )
        }
        if (
            !response.isSuccessful &&
                response.code() in PARAMETER_REJECTED_HTTP_CODES &&
                effectiveMaxTokens == null
        ) {
            Timber.tag(TAG).w(
                "Daily brief returned HTTP %d without max_tokens; retrying with max_tokens=%d",
                response.code(),
                DAILY_BRIEF_FALLBACK_MAX_TOKENS,
            )
            effectiveMaxTokens = DAILY_BRIEF_FALLBACK_MAX_TOKENS
            response =
                callApi(
                    initialRequest.copy(
                        maxTokens = effectiveMaxTokens,
                        thinking = effectiveThinking,
                        enableThinking = effectiveEnableThinking,
                    )
                )
        }
        if (!response.isSuccessful || response.body() == null) {
            val errorMsg =
                response.errorBody()?.string()?.takeIf { it.isNotBlank() }
                    ?: "HTTP ${response.code()}"
            return ApiResult.BizError(Exception(errorMsg))
        }

        val choice = response.body()?.choices?.firstOrNull()
        val content = choice?.message?.content.orEmpty()
        val reasoningContent: String? = choice?.message?.reasoningContent
        val finishReason = choice?.finishReason
        if (content.isBlank()) {
            Timber.tag(TAG).w(
                "Daily brief returned blank content (finish_reason=%s, reasoning_len=%d, max_tokens=%s)",
                finishReason,
                reasoningContent?.length ?: 0,
                effectiveMaxTokens,
            )
        }

        val parsed = parseDailyBriefResponse(content, candidates)
        return if (parsed.topics.isNotEmpty() || !parsed.rawFallbackMarkdown.isNullOrBlank()) {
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
