package me.ash.reader.domain.repository

import java.util.Date
import me.ash.reader.domain.model.ai.AiChatMessage
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.OpenAiResponseError
import me.ash.reader.infrastructure.net.openai.OpenAiResponseUsage
import me.ash.reader.infrastructure.net.openai.OpenAiResponsesResponse
import me.ash.reader.infrastructure.net.openai.ResponseOutputAnnotation
import me.ash.reader.infrastructure.net.openai.ResponseOutputContent
import me.ash.reader.infrastructure.net.openai.ResponseOutputItem
import me.ash.reader.infrastructure.net.openai.ResponseReasoningConfig
import me.ash.reader.infrastructure.net.openai.ResponseServerToolUse
import me.ash.reader.infrastructure.net.openai.ResponseWebSearchAction
import me.ash.reader.infrastructure.net.openai.ResponseWebSearchSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiChatRepositoryTest {

    private val repository = AiChatRepository()

    @Test
    fun buildRequestMessages_appendsCurrentQuestionOnce_afterPriorHistory() {
        val messages =
            repository.buildRequestMessages(
                prompt = "system prompt",
                articleTitle = "Title",
                feedName = "Feed",
                articleLink = "https://example.com",
                articleContent = "Article content",
                includeFullContent = true,
                selectedSnippet = "Selected text",
                history =
                    listOf(
                        AiChatMessage(
                            id = 1,
                            articleId = "article-1",
                            role = "user",
                            content = "first question",
                            contextType = "manual",
                            createdAt = Date(1),
                        ),
                        AiChatMessage(
                            id = 2,
                            articleId = "article-1",
                            role = "assistant",
                            content = "first answer",
                            contextType = "manual",
                            createdAt = Date(2),
                        ),
                    ),
                userQuestion = "current question",
            )

        assertEquals(listOf("system", "user", "user", "assistant", "user"), messages.map { it.role })
        assertEquals("current question", messages.last().content)
        assertEquals(1, messages.count { it.role == "user" && it.content == "current question" })
    }

    @Test
    fun buildRequestMessages_limitsHistoryToMostRecentEightMessages() {
        val history =
            (1..10).map { index ->
                AiChatMessage(
                    id = index.toLong(),
                    articleId = "article-1",
                    role = if (index % 2 == 0) "assistant" else "user",
                    content = "message-$index",
                    contextType = "manual",
                    createdAt = Date(index.toLong()),
                )
            }

        val messages =
            repository.buildRequestMessages(
                prompt = "system prompt",
                articleTitle = "Title",
                feedName = "Feed",
                articleLink = null,
                articleContent = "Article content",
                includeFullContent = false,
                selectedSnippet = null,
                history = history,
                userQuestion = "current question",
            )

        val historyContents = messages.drop(2).dropLast(1).map { it.content }
        assertEquals((3..10).map { "message-$it" }, historyContents)
        assertTrue(messages[1].content.contains("[Article]"))
    }

    @Test
    fun buildSystemPrompt_keepsSelectionAndFullTextRulesInternal() {
        val prompt =
            repository.buildSystemPrompt(
                prompt = "请基于提供的内容，用简体中文直接、清楚地回答问题；优先回答当前问题本身，不确定时请明确说明。",
                hasSelectedSnippet = true,
                includeFullContent = true,
            )

        assertTrue(prompt.contains("优先围绕选中内容回答"))
        assertTrue(prompt.contains("可将全文作为背景参考"))
        assertTrue(prompt.contains("不要编造"))
    }

    @Test
    fun buildSystemPrompt_doesNotOverrideCustomLanguagePrompt() {
        val prompt =
            repository.buildSystemPrompt(
                prompt = "Answer in concise English.",
                hasSelectedSnippet = false,
                includeFullContent = false,
            )

        assertTrue(prompt.contains("Answer in concise English."))
        assertFalse(prompt.contains("用简体中文回答"))
    }

    @Test
    fun buildResponsesRequest_enablesWebSearchToolAndKeepsChatContext() {
        val request =
            repository.buildResponsesRequest(
                model = "gpt-5.4-mini",
                prompt = "system prompt",
                articleTitle = "Title",
                feedName = "Feed",
                articleLink = "https://example.com",
                articleContent = "Article content",
                includeFullContent = true,
                selectedSnippet = null,
                history =
                    listOf(
                        AiChatMessage(
                            id = 1,
                            articleId = "article-1",
                            role = "assistant",
                            content = "prior answer",
                            contextType = "manual",
                            createdAt = Date(1),
                        )
                    ),
                userQuestion = "current question",
            )

        assertEquals("gpt-5.4-mini", request.model)
        assertEquals("web_search", request.tools.single().type)
        assertEquals("auto", request.toolChoice)
        assertTrue(request.instructions.contains("联网搜索工具"))
        assertEquals(listOf("user", "assistant", "user"), request.input.map { it.role })
        assertEquals("current question", request.input.last().content)
    }

    @Test
    fun buildWebSearchTestRequest_matchesAiChatResponsesPath() {
        val request = repository.buildWebSearchTestRequest(model = "gpt-5.4-mini")

        assertEquals("gpt-5.4-mini", request.model)
        assertEquals("web_search", request.tools.single().type)
        assertEquals("auto", request.toolChoice)
        assertEquals(listOf("user", "user"), request.input.map { it.role })
        assertTrue(request.instructions.contains("用户要求联网"))
        assertTrue(request.input.last().content.contains("今天北京天气"))
    }

    @Test
    fun extractResponsesReply_appendsUrlCitationSources() {
        val response =
            OpenAiResponsesResponse(
                output =
                    listOf(
                        ResponseOutputItem(
                            type = "message",
                            content =
                                listOf(
                                    ResponseOutputContent(
                                        type = "output_text",
                                        text = "这是搜索后的回答。",
                                        annotations =
                                            listOf(
                                                ResponseOutputAnnotation(
                                                    type = "url_citation",
                                                    url = "https://example.com/report",
                                                    title = "Example report",
                                                )
                                            ),
                                    )
                                ),
                        )
                    )
            )

        val reply = repository.extractResponsesReply(response)

        assertTrue(reply.contains("这是搜索后的回答。"))
        assertTrue(reply.contains("来源："))
        assertTrue(reply.contains("[Example report](https://example.com/report)"))
    }

    @Test
    fun parseResponsesBody_readsFinalResponseFromSseStream() {
        val rawBody =
            """
            event: response.created
            data: {"type":"response.created","response":{"status":"in_progress","output":[]}}

            event: response.completed
            data: {"type":"response.completed","response":{"status":"completed","output":[{"type":"web_search_call"},{"type":"message","content":[{"type":"output_text","text":"搜索后的回答"}]}]}}
            """.trimIndent()

        val response = repository.parseResponsesBody(rawBody)

        assertEquals("completed", response.status)
        assertEquals(listOf("web_search_call", "message"), response.output.map { it.type })
        assertEquals("搜索后的回答", repository.extractResponsesReply(response))
    }

    @Test
    fun deepSeekFlash_usesDeepSeekWebToolsAndDisablesReasoningOnlyForTest() {
        val chatRequest =
            repository.buildResponsesRequest(
                baseUrl = "https://api.deepseek.com",
                model = "deepseek-flash",
                prompt = "system prompt",
                articleTitle = "Title",
                feedName = "Feed",
                articleLink = null,
                articleContent = "Content",
                includeFullContent = false,
                selectedSnippet = null,
                history = emptyList(),
                userQuestion = "最新消息是什么",
            )
        val chatRequestV1 =
            repository.buildResponsesRequest(
                baseUrl = "https://api.deepseek.com/v1",
                model = "deepseek-flash",
                prompt = "system prompt",
                articleTitle = "Title",
                feedName = "Feed",
                articleLink = null,
                articleContent = "Content",
                includeFullContent = false,
                selectedSnippet = null,
                history = emptyList(),
                userQuestion = "最新消息是什么",
            )
        val testRequest =
            repository.buildWebSearchTestRequest(
                baseUrl = "https://api.deepseek.com",
                model = "deepseek-flash",
            )

        assertEquals(
            listOf("deepseek_web_search", "deepseek_read_url"),
            chatRequest.tools.map { it.type },
        )
        assertEquals(
            listOf("deepseek_web_search", "deepseek_read_url"),
            chatRequestV1.tools.map { it.type },
        )
        assertNull(chatRequest.reasoning)
        assertEquals(
            listOf("deepseek_web_search", "deepseek_read_url"),
            testRequest.tools.map { it.type },
        )
        assertEquals(ResponseReasoningConfig(effort = "none"), testRequest.reasoning)
    }

    @Test
    fun deepSeekV4Pro_keepsWebSearchToolWithoutMixingDeepSeekTools() {
        val chatRequest =
            repository.buildResponsesRequest(
                baseUrl = "https://api.deepseek.com",
                model = "deepseek-v4-pro",
                prompt = "system prompt",
                articleTitle = "Title",
                feedName = "Feed",
                articleLink = null,
                articleContent = "Content",
                includeFullContent = false,
                selectedSnippet = null,
                history = emptyList(),
                userQuestion = "最新消息是什么",
            )
        val testRequest =
            repository.buildWebSearchTestRequest(
                baseUrl = "https://api.deepseek.com",
                model = "deepseek-v4-pro",
            )

        assertEquals(listOf("web_search"), chatRequest.tools.map { it.type })
        assertNull(chatRequest.reasoning)
        assertEquals(listOf("web_search"), testRequest.tools.map { it.type })
        assertEquals(ResponseReasoningConfig(effort = "none"), testRequest.reasoning)
    }

    @Test
    fun nonDeepSeek_keepsWebSearchToolAndLeavesReasoningUnset() {
        val tools =
            repository.resolveWebSearchTools(
                baseUrl = "https://api.openai.com/v1",
                model = "gpt-5.4-mini",
            )
        val testRequest =
            repository.buildWebSearchTestRequest(
                baseUrl = "https://api.openai.com/v1",
                model = "gpt-5.4-mini",
            )

        assertEquals(listOf("web_search"), tools.map { it.type })
        assertEquals(listOf("web_search"), testRequest.tools.map { it.type })
        assertNull(testRequest.reasoning)
    }

    @Test
    fun evaluateWebSearchTestResponse_rejectsUnsearchedOrFailedResponses() {
        val plainTextReply =
            OpenAiResponsesResponse(
                status = "completed",
                output =
                    listOf(
                        ResponseOutputItem(
                            type = "message",
                            content =
                                listOf(
                                    ResponseOutputContent(
                                        type = "output_text",
                                        text = "抱歉，我无法联网搜索今天北京的天气。",
                                    )
                                ),
                        )
                    ),
            )
        val failedWebSearchCall =
            OpenAiResponsesResponse(
                status = "completed",
                output =
                    listOf(
                        ResponseOutputItem(type = "web_search_call", status = "failed", kind = "search"),
                        ResponseOutputItem(
                            type = "message",
                            content = listOf(ResponseOutputContent(type = "output_text", text = "搜索失败")),
                        ),
                    ),
            )
        val readLinkOnly =
            OpenAiResponsesResponse(
                status = "completed",
                output =
                    listOf(
                        ResponseOutputItem(
                            type = "web_search_call",
                            status = "completed",
                            kind = "read_link",
                        ),
                        ResponseOutputItem(
                            type = "message",
                            content = listOf(ResponseOutputContent(type = "output_text", text = "已阅读链接")),
                        ),
                    ),
            )
        val failedResponse =
            OpenAiResponsesResponse(
                status = "failed",
                error = OpenAiResponseError(message = "Upstream failed"),
                output =
                    listOf(
                        ResponseOutputItem(type = "web_search_call", status = "completed", kind = "search"),
                        ResponseOutputItem(
                            type = "message",
                            content = listOf(ResponseOutputContent(type = "output_text", text = "回答")),
                        ),
                    ),
            )

        assertTrue(repository.evaluateWebSearchTestResponse(plainTextReply) is ApiResult.BizError)
        assertTrue(repository.evaluateWebSearchTestResponse(failedWebSearchCall) is ApiResult.BizError)
        assertTrue(repository.evaluateWebSearchTestResponse(readLinkOnly) is ApiResult.BizError)
        assertTrue(repository.evaluateWebSearchTestResponse(failedResponse) is ApiResult.BizError)
    }

    @Test
    fun evaluateWebSearchTestResponse_acceptsExecutedSearchSignals() {
        val withCompletedSearchCall =
            OpenAiResponsesResponse(
                status = "completed",
                output =
                    listOf(
                        ResponseOutputItem(
                            type = "web_search_call",
                            status = "completed",
                            kind = "search",
                        ),
                        ResponseOutputItem(
                            type = "message",
                            content = listOf(ResponseOutputContent(type = "output_text", text = "今天晴。")),
                        ),
                    ),
            )
        val withServerToolUse =
            OpenAiResponsesResponse(
                status = "completed",
                output =
                    listOf(
                        ResponseOutputItem(
                            type = "message",
                            content = listOf(ResponseOutputContent(type = "output_text", text = "今天晴。")),
                        )
                    ),
                usage = OpenAiResponseUsage(serverToolUse = ResponseServerToolUse(toolSearch = 1)),
            )
        val withCitation =
            OpenAiResponsesResponse(
                status = "completed",
                output =
                    listOf(
                        ResponseOutputItem(
                            type = "message",
                            content =
                                listOf(
                                    ResponseOutputContent(
                                        type = "output_text",
                                        text = "今天晴。",
                                        annotations =
                                            listOf(
                                                ResponseOutputAnnotation(
                                                    type = "url_citation",
                                                    url = "https://example.com/weather",
                                                    title = "",
                                                )
                                            ),
                                    )
                                ),
                        )
                    ),
            )

        assertTrue(repository.evaluateWebSearchTestResponse(withCompletedSearchCall) is ApiResult.Success)
        assertTrue(repository.evaluateWebSearchTestResponse(withServerToolUse) is ApiResult.Success)
        assertTrue(repository.evaluateWebSearchTestResponse(withCitation) is ApiResult.Success)
    }

    @Test
    fun extractResponsesReply_fillsBlankCitationTitleFromWebSearchSources() {
        val response =
            OpenAiResponsesResponse(
                output =
                    listOf(
                        ResponseOutputItem(
                            type = "web_search_call",
                            status = "completed",
                            kind = "search",
                            action =
                                ResponseWebSearchAction(
                                    type = "search",
                                    sources =
                                        listOf(
                                            ResponseWebSearchSource(
                                                url = "https://example.com/weather",
                                                title = "北京天气预报",
                                            )
                                        ),
                                ),
                        ),
                        ResponseOutputItem(
                            type = "message",
                            content =
                                listOf(
                                    ResponseOutputContent(
                                        type = "output_text",
                                        text = "今天北京晴。",
                                        annotations =
                                            listOf(
                                                ResponseOutputAnnotation(
                                                    type = "url_citation",
                                                    url = "https://example.com/weather",
                                                    title = "",
                                                )
                                            ),
                                    )
                                ),
                        ),
                    )
            )

        val reply = repository.extractResponsesReply(response)

        assertTrue(reply.contains("[北京天气预报](https://example.com/weather)"))
    }

    @Test
    fun parseResponsesBody_handlesLeadingNewlinesAndSseKeepAliveFailures() {
        val jsonWithLeadingNewlines =
            "\n\n{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"正常响应\"}]}]}"
        val parsedJson = repository.parseResponsesBody(jsonWithLeadingNewlines)
        assertEquals("completed", parsedJson.status)
        assertEquals("正常响应", repository.extractResponsesReply(parsedJson))

        val sseWithKeepAliveAndFailure =
            """
            : keep-alive

            event: response.failed
            data: {"type":"response.failed","response":{"status":"failed","error":{"message":"Search backend error"},"output":[]}}
            """.trimIndent()
        val parsedFailure = repository.parseResponsesBody(sseWithKeepAliveAndFailure)
        assertEquals("failed", parsedFailure.status)
        assertEquals("Search backend error", parsedFailure.error?.message)
    }
}
