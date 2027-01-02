package me.ash.reader.domain.repository

import kotlinx.coroutines.runBlocking
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.ChatCompletionRequest
import me.ash.reader.infrastructure.net.openai.ChatCompletionResponse
import me.ash.reader.infrastructure.net.openai.ChatMessage
import me.ash.reader.infrastructure.net.openai.Choice
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response

class AiDailyBriefRepositoryTest {

    private val repository = AiDailyBriefRepository()

    private val sampleCandidates =
        listOf(
            DailyBriefCandidate(
                index = 1,
                articleId = "a1",
                title = "Sample headline",
                feedName = "Tech Feed",
                link = "https://example.com/a1",
                publishedAtMillis = 1_700_000_000_000L,
                snippet = "Short summary",
                hasAiSummary = false,
                isPriority = false,
            )
        )

    private val sampleMessages = listOf(ChatMessage(role = "user", content = "Generate brief"))

    private val validBriefJson =
        """
        {
          "headline": "今日重点",
          "topics": [
            {
              "title": "主题一",
              "summary": "摘要内容",
              "category": "科技",
              "articleIndices": [1]
            }
          ]
        }
        """.trimIndent()

    @Test
    fun executeDailyBriefCompletion_disablesThinkingAndOmitsMaxTokensForDeepSeek() = runBlocking {
        val requests = mutableListOf<ChatCompletionRequest>()

        val result =
            repository.executeDailyBriefCompletion(
                baseUrl = "https://api.deepseek.com/v1",
                model = "deepseek-chat",
                messages = sampleMessages,
                candidates = sampleCandidates,
            ) { request ->
                requests += request
                Response.success(
                    ChatCompletionResponse(
                        choices =
                            listOf(
                                Choice(
                                    message = ChatMessage(role = "assistant", content = validBriefJson),
                                    finishReason = "stop",
                                )
                            )
                    )
                )
            }

        assertTrue(result is ApiResult.Success)
        assertEquals(1, requests.size)
        assertEquals("disabled", requests.first().thinking?.type)
        assertNull(requests.first().enableThinking)
        assertNull(requests.first().maxTokens)
    }

    @Test
    fun executeDailyBriefCompletion_retriesWithoutThinkingOnHttp400() = runBlocking {
        val requests = mutableListOf<ChatCompletionRequest>()

        val result =
            repository.executeDailyBriefCompletion(
                baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
                model = "qwen-plus",
                messages = sampleMessages,
                candidates = sampleCandidates,
            ) { request ->
                requests += request
                if (requests.size == 1) {
                    Response.error(
                        400,
                        "{\"error\":\"enable_thinking unsupported\"}"
                            .toResponseBody("application/json".toMediaType()),
                    )
                } else {
                    Response.success(
                        ChatCompletionResponse(
                            choices =
                                listOf(
                                    Choice(
                                        message = ChatMessage(role = "assistant", content = validBriefJson),
                                        finishReason = "stop",
                                    )
                                )
                        )
                    )
                }
            }

        assertTrue(result is ApiResult.Success)
        assertEquals(2, requests.size)
        assertEquals(false, requests[0].enableThinking)
        assertNull(requests[0].maxTokens)
        assertNull(requests[1].thinking)
        assertNull(requests[1].enableThinking)
        assertNull(requests[1].maxTokens)
    }

    @Test
    fun executeDailyBriefCompletion_retriesWithFallbackMaxTokensWhenNullMaxTokensRejected() =
        runBlocking {
            val requests = mutableListOf<ChatCompletionRequest>()

            val result =
                repository.executeDailyBriefCompletion(
                    baseUrl = "https://api.example.com/v1",
                    model = "custom-model",
                    messages = sampleMessages,
                    candidates = sampleCandidates,
                ) { request ->
                    requests += request
                    if (requests.size == 1) {
                        Response.error(
                            400,
                            "{\"error\":\"max_tokens required\"}"
                                .toResponseBody("application/json".toMediaType()),
                        )
                    } else {
                        Response.success(
                            ChatCompletionResponse(
                                choices =
                                    listOf(
                                        Choice(
                                            message =
                                                ChatMessage(
                                                    role = "assistant",
                                                    content = validBriefJson,
                                                ),
                                            finishReason = "stop",
                                        )
                                    )
                            )
                        )
                    }
                }

            assertTrue(result is ApiResult.Success)
            val parsed = (result as ApiResult.Success).data
            assertEquals("今日重点", parsed.headline)
            assertEquals(1, parsed.topics.size)
            assertEquals(2, requests.size)
            assertNull(requests[0].maxTokens)
            assertEquals(8192, requests[1].maxTokens)
        }

    @Test
    fun executeDailyBriefCompletion_includesFinishReasonWhenStillEmpty() = runBlocking {
        val requests = mutableListOf<ChatCompletionRequest>()

        val result =
            repository.executeDailyBriefCompletion(
                baseUrl = "https://api.deepseek.com",
                model = "deepseek-reasoner",
                messages = sampleMessages,
                candidates = sampleCandidates,
            ) { request ->
                requests += request
                Response.success(
                    ChatCompletionResponse(
                        choices =
                            listOf(
                                Choice(
                                    message =
                                        ChatMessage(
                                            role = "assistant",
                                            content = "",
                                            reasoningContent = "仍在思考",
                                        ),
                                    finishReason = "length",
                                )
                            )
                    )
                )
            }

        assertTrue(result is ApiResult.BizError)
        assertEquals(1, requests.size)
        assertEquals(
            "Empty daily brief returned from API (finish_reason=length)",
            (result as ApiResult.BizError).exception.message,
        )
    }

    @Test
    fun executeDailyBriefCompletion_sendsJsonResponseFormatAndRetriesWithoutItWhenRejected() =
        runBlocking {
            val requests = mutableListOf<ChatCompletionRequest>()
            val jsonMessages =
                listOf(
                    ChatMessage(role = "system", content = "必须只返回合法 JSON"),
                    ChatMessage(role = "user", content = "Generate brief"),
                )

            val result =
                repository.executeDailyBriefCompletion(
                    baseUrl = "https://api.deepseek.com/v1",
                    model = "deepseek-chat",
                    messages = jsonMessages,
                    candidates = sampleCandidates,
                ) { request ->
                    requests += request
                    if (requests.size == 1) {
                        Response.error(
                            400,
                            "{\"error\":\"response_format json_object is not supported\"}"
                                .toResponseBody("application/json".toMediaType()),
                        )
                    } else {
                        Response.success(
                            ChatCompletionResponse(
                                choices =
                                    listOf(
                                        Choice(
                                            message = ChatMessage(role = "assistant", content = validBriefJson),
                                            finishReason = "stop",
                                        )
                                    )
                            )
                        )
                    }
                }

            assertTrue(result is ApiResult.Success)
            assertEquals(2, requests.size)
            assertEquals("json_object", requests[0].responseFormat?.type)
            assertEquals("disabled", requests[0].thinking?.type)
            assertNull(requests[1].responseFormat)
            assertEquals("disabled", requests[1].thinking?.type)
        }
}
