package me.ash.reader.infrastructure.net.openai

import com.google.gson.Gson
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class OpenAiApiServiceTest {

    @Test
    fun normalizeBaseUrlAddsTrailingSlash() {
        assertEquals(
            "https://api.openai.com/v1/",
            OpenAiApiService.normalizeBaseUrl("https://api.openai.com/v1"),
        )
    }

    @Test
    fun normalizeBaseUrlTrimsWhitespaceAndDuplicateTrailingSlashes() {
        assertEquals(
            "https://example.com/openai/",
            OpenAiApiService.normalizeBaseUrl("  https://example.com/openai///  "),
        )
    }

    @Test
    fun normalizeBaseUrlFallsBackToDefaultWhenBlank() {
        assertEquals(
            "https://api.openai.com/v1/",
            OpenAiApiService.normalizeBaseUrl("   "),
        )
    }

    @Test
    fun buildClientPreservesSharedTransportDefaults() {
        val client = OpenAiApiService.buildClient(apiKey = "test-api-key")

        assertEquals(TimeUnit.SECONDS.toMillis(30L), client.connectTimeoutMillis.toLong())
        assertTrue(client.retryOnConnectionFailure)
    }

    @Test
    fun buildClientConfiguresSummaryTimeoutsAndDisablesConnectionRetry() {
        val client =
            OpenAiApiService.buildClient(
                apiKey = "test-api-key",
                timeoutSeconds = 120L,
                callTimeoutSeconds = 120L,
                connectTimeoutSeconds = 15L,
                retryOnConnectionFailure = false,
            )

        assertEquals(TimeUnit.SECONDS.toMillis(15L), client.connectTimeoutMillis.toLong())
        assertEquals(TimeUnit.SECONDS.toMillis(120L), client.readTimeoutMillis.toLong())
        assertEquals(TimeUnit.SECONDS.toMillis(120L), client.writeTimeoutMillis.toLong())
        assertEquals(TimeUnit.SECONDS.toMillis(120L), client.callTimeoutMillis.toLong())
        assertFalse(client.retryOnConnectionFailure)
    }

    @Test
    fun openAiRequestModels_serializeOpenAiSnakeCaseFields() {
        val chatJson =
            Gson().toJson(
                ChatCompletionRequest(
                    model = "gpt-5.4-mini",
                    messages = listOf(ChatMessage(role = "user", content = "Hi")),
                    maxTokens = 8,
                    thinking = ChatThinkingConfig(type = "disabled"),
                )
            )
        val responsesJson =
            Gson().toJson(
                OpenAiResponsesRequest(
                    model = "gpt-5.4-mini",
                    instructions = "Answer directly.",
                    input = listOf(ResponseInputMessage(role = "user", content = "Hi")),
                    tools = listOf(ResponseTool(type = "web_search", searchContextSize = "medium")),
                    toolChoice = "auto",
                )
            )
        val deepSeekResponsesJson =
            Gson().toJson(
                OpenAiResponsesRequest(
                    model = "deepseek-flash",
                    instructions = "Answer directly.",
                    input = listOf(ResponseInputMessage(role = "user", content = "Hi")),
                    tools = listOf(ResponseTool(type = "deepseek_web_search")),
                    toolChoice = "auto",
                    reasoning = ResponseReasoningConfig(effort = "none"),
                    stream = true,
                )
            )

        assertTrue(chatJson.contains("\"max_tokens\":8"))
        assertTrue(chatJson.contains("\"thinking\":{\"type\":\"disabled\"}"))
        assertFalse(chatJson.contains("maxTokens"))
        assertFalse(chatJson.contains("\"stream\""))
        assertTrue(responsesJson.contains("\"tool_choice\":\"auto\""))
        assertTrue(responsesJson.contains("\"search_context_size\":\"medium\""))
        assertFalse(responsesJson.contains("\"reasoning\""))
        assertFalse(responsesJson.contains("\"stream\""))
        assertTrue(deepSeekResponsesJson.contains("\"reasoning\":{\"effort\":\"none\"}"))
        assertTrue(deepSeekResponsesJson.contains("\"stream\":true"))
    }

    @Test
    fun supportsThinkingToggle_matchesSupportedProviders() {
        assertTrue(supportsThinkingToggle("https://api.deepseek.com"))
        assertTrue(supportsThinkingToggle("https://api.deepseek.com/v1"))
        assertTrue(supportsThinkingToggle("https://dashscope.aliyuncs.com/compatible-mode/v1"))
        assertTrue(supportsThinkingToggle("https://api.siliconflow.cn/v1"))
        assertFalse(supportsThinkingToggle("https://api.openai.com/v1"))
    }
}
