package me.ash.reader.domain.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.ChatCompletionRequest
import me.ash.reader.infrastructure.net.openai.OpenAiApiService

private const val DAILY_BRIEF_TIMEOUT_SECONDS = 120L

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
            val request =
                ChatCompletionRequest(
                    model = model,
                    messages =
                        buildDailyBriefMessages(
                            dateLabel = dateLabel,
                            scopeLabel = scopeLabel,
                            candidates = candidates,
                            customPrompt = prompt,
                        ),
                    temperature = 0.3,
                    maxTokens = 4096,
                )
            val response =
                withTimeout((DAILY_BRIEF_TIMEOUT_SECONDS + 5L) * 1000L) {
                    service.createChatCompletion(request)
                }
            if (response.isSuccessful && response.body() != null) {
                val content = response.body()!!.choices.firstOrNull()?.message?.content.orEmpty()
                val parsed = parseDailyBriefResponse(content, candidates)
                if (parsed.topics.isNotEmpty() || !parsed.rawFallbackMarkdown.isNullOrBlank()) {
                    ApiResult.Success(parsed)
                } else {
                    ApiResult.BizError(Exception("Empty daily brief returned from API"))
                }
            } else {
                val errorMsg = response.errorBody()?.string() ?: "Unknown error"
                ApiResult.BizError(Exception(errorMsg))
            }
        } catch (e: TimeoutCancellationException) {
            ApiResult.NetworkError(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApiResult.NetworkError(e)
        }
    }
}
