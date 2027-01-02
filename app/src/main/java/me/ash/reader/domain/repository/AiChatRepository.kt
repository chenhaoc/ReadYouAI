package me.ash.reader.domain.repository

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.BufferedReader
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.infrastructure.android.AiUsageFeature
import me.ash.reader.infrastructure.android.AiUsageStatsStore
import me.ash.reader.infrastructure.android.estimateTokensFromText
import me.ash.reader.infrastructure.android.resolveLlmUsageProvider
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.ChatCompletionRequest
import me.ash.reader.infrastructure.net.openai.ChatCompletionResponse
import me.ash.reader.infrastructure.net.openai.ChatMessage
import me.ash.reader.infrastructure.net.openai.ChatStreamOptions
import me.ash.reader.infrastructure.net.openai.OpenAiApiService
import me.ash.reader.infrastructure.net.openai.OpenAiResponseError
import me.ash.reader.infrastructure.net.openai.OpenAiResponsesRequest
import me.ash.reader.infrastructure.net.openai.OpenAiResponsesResponse
import me.ash.reader.infrastructure.net.openai.ResponseInputMessage
import me.ash.reader.infrastructure.net.openai.ResponseOutputAnnotation
import me.ash.reader.infrastructure.net.openai.ResponseReasoningConfig
import me.ash.reader.infrastructure.net.openai.ResponseTool
import me.ash.reader.infrastructure.net.openai.resolveDisabledEnableThinking
import me.ash.reader.infrastructure.net.openai.resolveDisabledThinkingConfig
import me.ash.reader.infrastructure.net.openai.stripThinkTags
import org.jsoup.Jsoup
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor

sealed interface AiChatStreamPhase {
    data object Connecting : AiChatStreamPhase
    data object Thinking : AiChatStreamPhase
    data class Searching(val queries: List<String> = emptyList()) : AiChatStreamPhase
    data class ReadingPage(val url: String? = null) : AiChatStreamPhase
    data object Generating : AiChatStreamPhase
}

data class AiChatStreamProgress(
    val phase: AiChatStreamPhase = AiChatStreamPhase.Connecting,
    val partialText: String = "",
)

data class AiChatReplyResult(
    val content: String,
    val usedWebSearch: Boolean = false,
    val webSearchSourceCount: Int = 0,
    val fellBackToOffline: Boolean = false,
    val promptTokens: Int? = null,
    val completionTokens: Int? = null,
    val rawOutputForEstimate: String? = null,
)

@Singleton
class AiChatRepository {
    private val usageStatsStore: AiUsageStatsStore?

    @Inject
    constructor(usageStatsStore: AiUsageStatsStore) {
        this.usageStatsStore = usageStatsStore
    }

    constructor() {
        this.usageStatsStore = null
    }

    suspend fun testWebSearch(
        baseUrl: String,
        apiKey: String,
        model: String,
    ): ApiResult<Unit> {
        return try {
            val service = OpenAiApiService.getInstance(
                baseUrl = baseUrl,
                apiKey = apiKey,
                timeoutSeconds = AI_WEB_SEARCH_TEST_TIMEOUT_SECONDS,
                callTimeoutSeconds = AI_WEB_SEARCH_TEST_TIMEOUT_SECONDS,
            )
            val response =
                service.createRawResponse(
                    buildWebSearchTestRequest(model = model, baseUrl = baseUrl)
                )
            if (response.isSuccessful && response.body() != null) {
                val rawBody = response.body()!!.string()
                val body = parseResponsesBody(rawBody)
                evaluateWebSearchTestResponse(body)
            } else {
                val errorMsg = response.errorBody()?.string() ?: "Unknown error"
                ApiResult.BizError(Exception(errorMsg))
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Exception) {
            ApiResult.NetworkError(error)
        }
    }

    suspend fun requestReply(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        history: List<me.ash.reader.domain.model.ai.AiChatMessage>,
        userQuestion: String,
        articlePublishedAt: String? = null,
        webSearchEnabled: Boolean = true,
        thinkingEnabled: Boolean = false,
    ): ApiResult<String> =
        when (
            val result =
                requestReplyStreaming(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = model,
                    prompt = prompt,
                    articleTitle = articleTitle,
                    feedName = feedName,
                    articleLink = articleLink,
                    articlePublishedAt = articlePublishedAt,
                    articleContent = articleContent,
                    includeFullContent = includeFullContent,
                    selectedSnippet = selectedSnippet,
                    history = history,
                    userQuestion = userQuestion,
                    webSearchEnabled = webSearchEnabled,
                    thinkingEnabled = thinkingEnabled,
                )
        ) {
            is ApiResult.Success -> ApiResult.Success(result.data.content)
            is ApiResult.BizError -> ApiResult.BizError(result.exception)
            is ApiResult.NetworkError -> ApiResult.NetworkError(result.exception)
            is ApiResult.UnknownError -> ApiResult.UnknownError(result.throwable)
        }

    suspend fun requestReplyStreaming(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articlePublishedAt: String? = null,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        history: List<me.ash.reader.domain.model.ai.AiChatMessage>,
        userQuestion: String,
        webSearchEnabled: Boolean = true,
        thinkingEnabled: Boolean = false,
        maxArticleChars: Int = MAX_AI_CHAT_ARTICLE_CHARS,
        isPlainTextContext: Boolean = false,
        onProgress: (AiChatStreamProgress) -> Unit = {},
    ): ApiResult<AiChatReplyResult> {
        onProgress(AiChatStreamProgress(phase = AiChatStreamPhase.Connecting))
        if (webSearchEnabled) {
            var emittedText = false
            val responsesResult =
                requestReplyStreamingWithResponses(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = model,
                    prompt = prompt,
                    articleTitle = articleTitle,
                    feedName = feedName,
                    articleLink = articleLink,
                    articlePublishedAt = articlePublishedAt,
                    articleContent = articleContent,
                    includeFullContent = includeFullContent,
                    selectedSnippet = selectedSnippet,
                    history = history,
                    userQuestion = userQuestion,
                    webSearchEnabled = true,
                    thinkingEnabled = thinkingEnabled,
                    maxArticleChars = maxArticleChars,
                    isPlainTextContext = isPlainTextContext,
                    onProgress = { progress ->
                        if (progress.partialText.isNotBlank()) {
                            emittedText = true
                        }
                        onProgress(progress)
                    },
                )
            if (responsesResult is ApiResult.Success || emittedText) {
                return responsesResult
            }
            onProgress(AiChatStreamProgress(phase = AiChatStreamPhase.Connecting))
            return when (
                val fallbackResult =
                    requestReplyStreamingWithChatCompletions(
                        baseUrl = baseUrl,
                        apiKey = apiKey,
                        model = model,
                        prompt = prompt,
                        articleTitle = articleTitle,
                        feedName = feedName,
                        articleLink = articleLink,
                        articlePublishedAt = articlePublishedAt,
                        articleContent = articleContent,
                        includeFullContent = includeFullContent,
                        selectedSnippet = selectedSnippet,
                        history = history,
                        userQuestion = userQuestion,
                        thinkingEnabled = thinkingEnabled,
                        maxArticleChars = maxArticleChars,
                        isPlainTextContext = isPlainTextContext,
                        onProgress = onProgress,
                    )
            ) {
                is ApiResult.Success ->
                    ApiResult.Success(fallbackResult.data.copy(fellBackToOffline = true))
                else -> fallbackResult
            }
        }

        return requestReplyStreamingWithChatCompletions(
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            prompt = prompt,
            articleTitle = articleTitle,
            feedName = feedName,
            articleLink = articleLink,
            articlePublishedAt = articlePublishedAt,
            articleContent = articleContent,
            includeFullContent = includeFullContent,
            selectedSnippet = selectedSnippet,
            history = history,
            userQuestion = userQuestion,
            thinkingEnabled = thinkingEnabled,
            maxArticleChars = maxArticleChars,
            isPlainTextContext = isPlainTextContext,
            onProgress = onProgress,
        )
    }

    private suspend fun requestReplyStreamingWithResponses(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articlePublishedAt: String?,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        history: List<me.ash.reader.domain.model.ai.AiChatMessage>,
        userQuestion: String,
        webSearchEnabled: Boolean,
        thinkingEnabled: Boolean,
        maxArticleChars: Int,
        isPlainTextContext: Boolean,
        onProgress: (AiChatStreamProgress) -> Unit,
    ): ApiResult<AiChatReplyResult> =
        withContext(Dispatchers.IO) {
            try {
                val service = OpenAiApiService.getInstance(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    timeoutSeconds = AI_CHAT_RESPONSES_TIMEOUT_SECONDS,
                    callTimeoutSeconds = AI_CHAT_RESPONSES_CALL_TIMEOUT_SECONDS,
                )
                val request =
                    buildResponsesRequest(
                        baseUrl = baseUrl,
                        model = model,
                        prompt = prompt,
                        articleTitle = articleTitle,
                        feedName = feedName,
                        articleLink = articleLink,
                        articlePublishedAt = articlePublishedAt,
                        articleContent = articleContent,
                        includeFullContent = includeFullContent,
                        selectedSnippet = selectedSnippet,
                        history = history,
                        userQuestion = userQuestion,
                        webSearchEnabled = webSearchEnabled,
                        thinkingEnabled = thinkingEnabled,
                        stream = true,
                        maxArticleChars = maxArticleChars,
                        isPlainTextContext = isPlainTextContext,
                    )
                val response = service.createStreamingResponse(request)
                if (response.isSuccessful && response.body() != null) {
                    val responseBody = response.body()!!
                    val cancelHandle =
                        coroutineContext[Job]?.invokeOnCompletion { cause ->
                            if (cause != null) {
                                closeResponseBodyAsync(responseBody)
                            }
                        }
                    try {
                        val result =
                            responseBody.byteStream().bufferedReader(Charsets.UTF_8).use { reader ->
                                consumeResponsesSseStream(reader = reader, onProgress = onProgress)
                            }
                        if (result is ApiResult.Success) {
                            val promptText =
                                buildString {
                                    appendLine(request.instructions)
                                    request.input.forEach { appendLine(it.content) }
                                }
                            recordChatUsage(
                                baseUrl = baseUrl,
                                model = model,
                                promptText = promptText,
                                reply = result.data,
                            )
                        }
                        result
                    } finally {
                        cancelHandle?.dispose()
                    }
                } else {
                    val errorMsg = response.errorBody()?.string() ?: "Unknown error"
                    ApiResult.BizError(Exception(errorMsg))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                ApiResult.NetworkError(error)
            }
        }

    private suspend fun requestReplyStreamingWithChatCompletions(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articlePublishedAt: String?,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        history: List<me.ash.reader.domain.model.ai.AiChatMessage>,
        userQuestion: String,
        thinkingEnabled: Boolean,
        maxArticleChars: Int,
        isPlainTextContext: Boolean,
        onProgress: (AiChatStreamProgress) -> Unit,
    ): ApiResult<AiChatReplyResult> =
        withContext(Dispatchers.IO) {
            try {
                val service = OpenAiApiService.getInstance(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    timeoutSeconds = AI_CHAT_RESPONSES_TIMEOUT_SECONDS,
                    callTimeoutSeconds = AI_CHAT_RESPONSES_CALL_TIMEOUT_SECONDS,
                )
                val messages =
                    buildRequestMessages(
                        prompt = prompt,
                        articleTitle = articleTitle,
                        feedName = feedName,
                        articleLink = articleLink,
                        articlePublishedAt = articlePublishedAt,
                        articleContent = articleContent,
                        includeFullContent = includeFullContent,
                        selectedSnippet = selectedSnippet,
                        history = history,
                        userQuestion = userQuestion,
                        maxArticleChars = maxArticleChars,
                        isPlainTextContext = isPlainTextContext,
                    )
                val thinkingConfig =
                    if (thinkingEnabled) null else resolveDisabledThinkingConfig(baseUrl)
                val enableThinking =
                    if (thinkingEnabled) null else resolveDisabledEnableThinking(baseUrl)
                val maxTokens = if (thinkingEnabled) null else AI_CHAT_NON_THINKING_MAX_TOKENS
                var request =
                    ChatCompletionRequest(
                        model = model,
                        messages = messages,
                        temperature = 0.4,
                        maxTokens = maxTokens,
                        thinking = thinkingConfig,
                        enableThinking = enableThinking,
                        stream = true,
                        streamOptions = ChatStreamOptions(includeUsage = true),
                    )
                var response = service.createStreamingChatCompletion(request)
                if (
                    !response.isSuccessful &&
                        (response.code() == 400 || response.code() == 422) &&
                        (request.thinking != null ||
                            request.enableThinking != null ||
                            request.streamOptions != null)
                ) {
                    response.errorBody()?.close()
                    request = request.copy(thinking = null, enableThinking = null, streamOptions = null)
                    response = service.createStreamingChatCompletion(request)
                }
                if (response.isSuccessful && response.body() != null) {
                    val responseBody = response.body()!!
                    val cancelHandle =
                        coroutineContext[Job]?.invokeOnCompletion { cause ->
                            if (cause != null) {
                                closeResponseBodyAsync(responseBody)
                            }
                        }
                    try {
                        val result =
                            responseBody.byteStream().bufferedReader(Charsets.UTF_8).use { reader ->
                                consumeChatCompletionsSseStream(reader = reader, onProgress = onProgress)
                            }
                        if (result is ApiResult.Success) {
                            recordChatUsage(
                                baseUrl = baseUrl,
                                model = model,
                                promptText = messages.joinToString("\n") { it.content },
                                reply = result.data,
                            )
                        }
                        result
                    } finally {
                        cancelHandle?.dispose()
                    }
                } else {
                    val errorMsg = response.errorBody()?.string() ?: "Unknown error"
                    ApiResult.BizError(Exception(errorMsg))
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                ApiResult.NetworkError(error)
            }
        }

    internal fun consumeResponsesSseStream(
        reader: BufferedReader,
        onProgress: (AiChatStreamProgress) -> Unit = {},
    ): ApiResult<AiChatReplyResult> {
        var firstNonBlankLine: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isNotBlank()) {
                firstNonBlankLine = line
                break
            }
        }
        val initialLine =
            firstNonBlankLine
                ?: return ApiResult.BizError(Exception("No output text returned from Responses API"))
        if (initialLine.trimStart().startsWith("{")) {
            val rawJson = buildString {
                appendLine(initialLine)
                while (true) {
                    val line = reader.readLine() ?: break
                    appendLine(line)
                }
            }
            val body = parseResponsesBody(rawJson)
            return finalizeResponsesResult(
                body = body,
                accumulatedText = "",
                collectedCitations = emptyList(),
                sourceTitlesByUrl = emptyMap(),
                sawSearchCall = false,
            )
        }

        val textBuilder = StringBuilder()
        val collectedCitations = mutableListOf<ResponseOutputAnnotation>()
        val sourceTitlesByUrl = linkedMapOf<String, String>()
        var lastQueries: List<String> = emptyList()
        var sawSearchCall = false
        var finalResponse: OpenAiResponsesResponse? = null
        var currentEvent: String? = null
        var lastEmitAtMs = 0L
        var emittedAnyText = false

        fun handleEvent(eventName: String?, data: String) {
            if (data.isBlank() || data == "[DONE]") return
            val element = runCatching { JsonParser.parseString(data) }.getOrNull() ?: return
            val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return
            val resolvedType =
                eventName?.takeIf { it.isNotBlank() }
                    ?: obj.get("type")?.takeIf { !it.isJsonNull }?.asString.orEmpty()

            when (resolvedType) {
                "response.output_item.added" -> {
                    val item = obj.getAsJsonObjectOrNull("item") ?: return
                    when (item.getStringOrNull("type")) {
                        "reasoning" -> {
                            onProgress(
                                AiChatStreamProgress(
                                    phase = AiChatStreamPhase.Thinking,
                                    partialText = textBuilder.toString(),
                                )
                            )
                        }

                        "web_search_call" -> {
                            val kind = item.getStringOrNull("kind")
                            val action = item.getAsJsonObjectOrNull("action")
                            val actionType = action?.getStringOrNull("type")
                            if (
                                kind.equals("read_link", ignoreCase = true) ||
                                    actionType.equals("open_page", ignoreCase = true) ||
                                    actionType.equals("find_in_page", ignoreCase = true)
                            ) {
                                onProgress(
                                    AiChatStreamProgress(
                                        phase = AiChatStreamPhase.ReadingPage(
                                            url = action?.getStringOrNull("url")
                                        ),
                                        partialText = textBuilder.toString(),
                                    )
                                )
                            } else {
                                val queries =
                                    action?.get("queries")
                                        ?.takeIf { it.isJsonArray }
                                        ?.asJsonArray
                                        ?.mapNotNull { q ->
                                            q.takeIf { it.isJsonPrimitive }
                                                ?.asString
                                                ?.trim()
                                                ?.takeIf { it.isNotEmpty() }
                                        }
                                        .orEmpty()
                                if (queries.isNotEmpty()) {
                                    lastQueries = queries
                                }
                                onProgress(
                                    AiChatStreamProgress(
                                        phase = AiChatStreamPhase.Searching(lastQueries),
                                        partialText = textBuilder.toString(),
                                    )
                                )
                            }
                        }
                    }
                }

                "response.web_search_call.in_progress",
                "response.web_search_call.searching" -> {
                    onProgress(
                        AiChatStreamProgress(
                            phase = AiChatStreamPhase.Searching(lastQueries),
                            partialText = textBuilder.toString(),
                        )
                    )
                }

                "response.output_item.done" -> {
                    val item = obj.getAsJsonObjectOrNull("item") ?: return
                    if (item.getStringOrNull("type") == "web_search_call") {
                        val status = item.getStringOrNull("status")
                        val kind = item.getStringOrNull("kind")
                        if (
                            !status.equals("failed", ignoreCase = true) &&
                                !kind.equals("read_link", ignoreCase = true)
                        ) {
                            sawSearchCall = true
                        }
                        item.getAsJsonObjectOrNull("action")
                            ?.get("sources")
                            ?.takeIf { it.isJsonArray }
                            ?.asJsonArray
                            ?.forEach { sourceEl ->
                                val sourceObj = sourceEl.takeIf { it.isJsonObject }?.asJsonObject
                                    ?: return@forEach
                                val url = sourceObj.getStringOrNull("url")?.takeIf { it.isNotBlank() }
                                    ?: return@forEach
                                val title = sourceObj.getStringOrNull("title")?.takeIf { it.isNotBlank() }
                                    ?: return@forEach
                                sourceTitlesByUrl[url] = title
                            }
                    }
                }

                "response.reasoning_text.delta",
                "response.reasoning_summary_text.delta" -> {
                    val now = System.currentTimeMillis()
                    if (now - lastEmitAtMs >= STREAM_EMIT_INTERVAL_MS) {
                        lastEmitAtMs = now
                        onProgress(
                            AiChatStreamProgress(
                                phase = AiChatStreamPhase.Thinking,
                                partialText = textBuilder.toString(),
                            )
                        )
                    }
                }

                "response.output_text.delta" -> {
                    val delta = obj.getStringOrNull("delta").orEmpty()
                    if (delta.isNotEmpty()) {
                        textBuilder.append(delta)
                        val now = System.currentTimeMillis()
                        if (!emittedAnyText || now - lastEmitAtMs >= STREAM_EMIT_INTERVAL_MS) {
                            emittedAnyText = true
                            lastEmitAtMs = now
                            onProgress(
                                AiChatStreamProgress(
                                    phase = AiChatStreamPhase.Generating,
                                    partialText = textBuilder.toString(),
                                )
                            )
                        }
                    }
                }

                "response.output_text.annotation.added" -> {
                    val annotationObj = obj.getAsJsonObjectOrNull("annotation") ?: return
                    val annotation =
                        runCatching {
                            gson.fromJson(annotationObj, ResponseOutputAnnotation::class.java)
                        }.getOrNull() ?: return
                    if (annotation.type == "url_citation" && !annotation.url.isNullOrBlank()) {
                        collectedCitations += annotation
                    }
                }

                "response.completed",
                "response.incomplete" -> {
                    parseResponseEventData(data)?.let { parsed ->
                        finalResponse = parsed
                    }
                }

                "response.failed" -> {
                    val parsed = parseResponseEventData(data)
                    finalResponse = parsed ?: OpenAiResponsesResponse(
                        status = "failed",
                        error = OpenAiResponseError(
                            message = obj.getAsJsonObjectOrNull("error")?.getStringOrNull("message")
                                ?: "Response failed"
                        ),
                    )
                }

                "error" -> {
                    val message =
                        obj.getAsJsonObjectOrNull("error")?.getStringOrNull("message")
                            ?: obj.getStringOrNull("message")
                            ?: "Response failed"
                    finalResponse = OpenAiResponsesResponse(
                        status = "failed",
                        error = OpenAiResponseError(message = message),
                    )
                }
            }
        }

        var line: String? = initialLine
        while (line != null) {
            val trimmed = line.trim()
            when {
                trimmed.startsWith("event:") -> {
                    currentEvent = trimmed.removePrefix("event:").trim()
                }

                trimmed.startsWith("data:") -> {
                    val data = trimmed.removePrefix("data:").trim()
                    handleEvent(currentEvent, data)
                    if (finalResponse?.status.equals("failed", ignoreCase = true)) {
                        return ApiResult.BizError(
                            Exception(finalResponse?.error?.message ?: "Response failed")
                        )
                    }
                }

                trimmed.isEmpty() -> {
                    currentEvent = null
                }
            }
            line = reader.readLine()
        }

        return finalizeResponsesResult(
            body = finalResponse,
            accumulatedText = textBuilder.toString(),
            collectedCitations = collectedCitations,
            sourceTitlesByUrl = sourceTitlesByUrl,
            sawSearchCall = sawSearchCall,
        )
    }

    private fun finalizeResponsesResult(
        body: OpenAiResponsesResponse?,
        accumulatedText: String,
        collectedCitations: List<ResponseOutputAnnotation>,
        sourceTitlesByUrl: Map<String, String>,
        sawSearchCall: Boolean,
    ): ApiResult<AiChatReplyResult> {
        if (body != null && (body.status.equals("failed", ignoreCase = true) || body.error != null)) {
            return ApiResult.BizError(Exception(body.error?.message ?: "Response failed"))
        }
        val mergedTitles = LinkedHashMap<String, String>(sourceTitlesByUrl)
        body?.output
            ?.mapNotNull { it.action?.sources }
            ?.flatten()
            ?.forEach { source ->
                val url = source.url?.takeIf { it.isNotBlank() } ?: return@forEach
                val title = source.title?.takeIf { it.isNotBlank() } ?: return@forEach
                mergedTitles[url] = title
            }
        val bodyReply = body?.let { extractResponsesReply(it) }.orEmpty()
        val finalReply =
            if (bodyReply.isNotBlank()) {
                bodyReply
            } else {
                val baseText = accumulatedText.trim()
                if (baseText.isBlank()) {
                    ""
                } else {
                    val normalizedSources =
                        collectedCitations
                            .filter { it.type == "url_citation" && !it.url.isNullOrBlank() }
                            .map { annotation ->
                                if (annotation.title.isNullOrBlank()) {
                                    annotation.copy(title = mergedTitles[annotation.url])
                                } else {
                                    annotation
                                }
                            }
                            .distinctBy { it.url }
                            .take(MAX_WEB_SEARCH_SOURCES)
                    appendWebSearchSources(baseText, normalizedSources)
                }
            }
        if (finalReply.isBlank()) {
            val errorMsg =
                body?.incompleteDetails?.reason?.let { "Response incomplete: $it" }
                    ?: "No output text returned from Responses API"
            return ApiResult.BizError(Exception(errorMsg))
        }
        val bodyCitations =
            body?.output
                ?.flatMap { it.content }
                ?.flatMap { it.annotations }
                ?.filter { it.type == "url_citation" && !it.url.isNullOrBlank() }
                .orEmpty()
        val uniqueSourceCount =
            (bodyCitations + collectedCitations)
                .mapNotNull { it.url?.takeIf { url -> url.isNotBlank() } }
                .distinct()
                .size
        val usedWebSearch =
            (body != null && hasExecutedWebSearch(body)) ||
                sawSearchCall ||
                uniqueSourceCount > 0
        return ApiResult.Success(
            AiChatReplyResult(
                content = finalReply,
                usedWebSearch = usedWebSearch,
                webSearchSourceCount = uniqueSourceCount,
                fellBackToOffline = false,
                promptTokens = body?.usage?.inputTokens,
                completionTokens = body?.usage?.outputTokens,
            )
        )
    }

    internal fun consumeChatCompletionsSseStream(
        reader: BufferedReader,
        onProgress: (AiChatStreamProgress) -> Unit = {},
    ): ApiResult<AiChatReplyResult> {
        var firstNonBlankLine: String? = null
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isNotBlank()) {
                firstNonBlankLine = line
                break
            }
        }
        val initialLine =
            firstNonBlankLine
                ?: return ApiResult.BizError(Exception("No choices returned from API"))
        if (initialLine.trimStart().startsWith("{")) {
            val rawJson = buildString {
                appendLine(initialLine)
                while (true) {
                    val line = reader.readLine() ?: break
                    appendLine(line)
                }
            }
            val parsed = runCatching {
                gson.fromJson(rawJson, ChatCompletionResponse::class.java)
            }.getOrNull()
            val rawContent = parsed?.choices?.firstOrNull()?.message?.content.orEmpty()
            val cleaned = stripThinkTags(rawContent)
            return if (cleaned.isNotBlank()) {
                ApiResult.Success(
                    AiChatReplyResult(
                        content = cleaned,
                        promptTokens = parsed?.usage?.promptTokens,
                        completionTokens = parsed?.usage?.completionTokens,
                    )
                )
            } else {
                val errorMsg =
                    runCatching {
                        JsonParser.parseString(rawJson)
                            .takeIf { it.isJsonObject }
                            ?.asJsonObject
                            ?.getAsJsonObjectOrNull("error")
                            ?.getStringOrNull("message")
                    }.getOrNull() ?: "No choices returned from API"
                ApiResult.BizError(Exception(errorMsg))
            }
        }

        val rawBuilder = StringBuilder()
        val reasoningBuilder = StringBuilder()
        var lastEmitAtMs = 0L
        var emittedAnyText = false
        var emittedThinking = false
        var observedPromptTokens: Int? = null
        var observedCompletionTokens: Int? = null
        var line: String? = initialLine
        while (line != null) {
            val trimmed = line.trim()
            if (trimmed.startsWith("data:")) {
                val data = trimmed.removePrefix("data:").trim()
                if (data == "[DONE]") break
                if (data.isNotBlank()) {
                    val obj =
                        runCatching { JsonParser.parseString(data) }
                            .getOrNull()
                            ?.takeIf { it.isJsonObject }
                            ?.asJsonObject
                    if (obj != null) {
                        val errorMessage =
                            obj.getAsJsonObjectOrNull("error")?.getStringOrNull("message")
                        if (!errorMessage.isNullOrBlank()) {
                            return ApiResult.BizError(Exception(errorMessage))
                        }
                        obj.getAsJsonObjectOrNull("usage")?.let { usageObj ->
                            val pt =
                                usageObj.getIntOrNull("prompt_tokens")
                                    ?: usageObj.getIntOrNull("input_tokens")
                            val ct =
                                usageObj.getIntOrNull("completion_tokens")
                                    ?: usageObj.getIntOrNull("output_tokens")
                            if (pt != null) observedPromptTokens = pt
                            if (ct != null) observedCompletionTokens = ct
                        }
                        val deltaObj =
                            obj.get("choices")
                                ?.takeIf { it.isJsonArray }
                                ?.asJsonArray
                                ?.firstOrNull()
                                ?.takeIf { it.isJsonObject }
                                ?.asJsonObject
                                ?.getAsJsonObjectOrNull("delta")
                        if (deltaObj != null) {
                            val reasoningDelta = deltaObj.getStringOrNull("reasoning_content").orEmpty()
                            if (reasoningDelta.isNotEmpty()) {
                                reasoningBuilder.append(reasoningDelta)
                                if (rawBuilder.isEmpty()) {
                                    val now = System.currentTimeMillis()
                                    if (!emittedThinking || now - lastEmitAtMs >= STREAM_EMIT_INTERVAL_MS) {
                                        emittedThinking = true
                                        lastEmitAtMs = now
                                        onProgress(
                                            AiChatStreamProgress(
                                                phase = AiChatStreamPhase.Thinking,
                                                partialText = "",
                                            )
                                        )
                                    }
                                }
                            }
                            val contentDelta = deltaObj.getStringOrNull("content").orEmpty()
                            if (contentDelta.isNotEmpty()) {
                                rawBuilder.append(contentDelta)
                                val rawNow = rawBuilder.toString()
                                val insideThink = isInsideUnclosedThinkTag(rawNow)
                                if (insideThink) {
                                    val now = System.currentTimeMillis()
                                    if (!emittedThinking || now - lastEmitAtMs >= STREAM_EMIT_INTERVAL_MS) {
                                        emittedThinking = true
                                        lastEmitAtMs = now
                                        onProgress(
                                            AiChatStreamProgress(
                                                phase = AiChatStreamPhase.Thinking,
                                                partialText = stripThinkTags(rawNow),
                                            )
                                        )
                                    }
                                } else {
                                    val now = System.currentTimeMillis()
                                    if (!emittedAnyText || now - lastEmitAtMs >= STREAM_EMIT_INTERVAL_MS) {
                                        emittedAnyText = true
                                        lastEmitAtMs = now
                                        onProgress(
                                            AiChatStreamProgress(
                                                phase = AiChatStreamPhase.Generating,
                                                partialText = stripThinkTags(rawNow),
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            line = reader.readLine()
        }

        val rawCombined =
            buildString {
                if (reasoningBuilder.isNotEmpty()) {
                    append(reasoningBuilder)
                    append('\n')
                }
                append(rawBuilder)
            }
        val cleaned = stripThinkTags(rawBuilder.toString())
        return if (cleaned.isNotBlank()) {
            ApiResult.Success(
                AiChatReplyResult(
                    content = cleaned,
                    promptTokens = observedPromptTokens,
                    completionTokens = observedCompletionTokens,
                    rawOutputForEstimate = rawCombined.takeIf { it.isNotBlank() },
                )
            )
        } else {
            ApiResult.BizError(Exception("No choices returned from API"))
        }
    }

    private fun closeResponseBodyAsync(responseBody: okhttp3.ResponseBody) {
        CoroutineScope(Dispatchers.IO).launch {
            runCatching { responseBody.close() }
        }
    }

    private fun recordChatUsage(
        baseUrl: String = "",
        model: String,
        promptText: String,
        reply: AiChatReplyResult,
    ) {
        val store = usageStatsStore ?: return
        val provider = resolveLlmUsageProvider(baseUrl)
        val exactPrompt = reply.promptTokens
        val exactCompletion = reply.completionTokens
        if (exactPrompt != null || exactCompletion != null) {
            val p = exactPrompt ?: 0
            val c = exactCompletion ?: 0
            if (p > 0 || c > 0) {
                store.recordLlmUsage(
                    feature = AiUsageFeature.CHAT,
                    model = model,
                    promptTokens = p,
                    completionTokens = c,
                    isEstimated = false,
                    provider = provider,
                )
                return
            }
        }
        store.recordLlmUsage(
            feature = AiUsageFeature.CHAT,
            model = model,
            promptTokens = estimateTokensFromText(promptText),
            completionTokens = estimateTokensFromText(reply.rawOutputForEstimate ?: reply.content),
            isEstimated = true,
            provider = provider,
        )
    }

    private fun isInsideUnclosedThinkTag(rawContent: String): Boolean {
        val lastOpen = rawContent.lastIndexOf("<think>", ignoreCase = true)
        if (lastOpen < 0) return false
        val lastClose = rawContent.lastIndexOf("</think>", ignoreCase = true)
        return lastClose < lastOpen
    }

    private fun JsonObject.getAsJsonObjectOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.getStringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.getIntOrNull(key: String): Int? =
        runCatching { get(key)?.takeIf { it.isJsonPrimitive }?.asInt }.getOrNull()

    internal fun resolveWebSearchTools(
        baseUrl: String,
        model: String,
    ): List<ResponseTool> {
        if (isDeepSeekBaseUrl(baseUrl) && !isDeepSeekV4ProModel(model)) {
            return listOf(
                ResponseTool(type = DEEPSEEK_WEB_SEARCH_TOOL_TYPE),
                ResponseTool(type = DEEPSEEK_READ_URL_TOOL_TYPE),
            )
        }
        return listOf(ResponseTool(type = WEB_SEARCH_TOOL_TYPE))
    }

    internal fun resolveWebSearchTestReasoning(baseUrl: String): ResponseReasoningConfig? =
        resolveChatResponsesReasoning(baseUrl = baseUrl, thinkingEnabled = false)

    internal fun resolveChatResponsesReasoning(
        baseUrl: String,
        thinkingEnabled: Boolean,
    ): ResponseReasoningConfig? =
        if (!thinkingEnabled && isDeepSeekBaseUrl(baseUrl)) {
            ResponseReasoningConfig(effort = "none")
        } else {
            null
        }

    private fun isDeepSeekBaseUrl(baseUrl: String): Boolean =
        baseUrl.trim().contains("api.deepseek.com", ignoreCase = true)

    private fun isDeepSeekV4ProModel(model: String): Boolean =
        model.trim().startsWith("deepseek-v4-pro", ignoreCase = true)

    internal fun hasExecutedWebSearch(response: OpenAiResponsesResponse): Boolean {
        if (response.status.equals("failed", ignoreCase = true) || response.error != null) {
            return false
        }
        val serverToolUse = response.usage?.serverToolUse
        val hasServerToolSearch =
            (serverToolUse?.toolSearch ?: 0) > 0 ||
                (serverToolUse?.toolImageSearch ?: 0) > 0 ||
                (serverToolUse?.webSearchRequests ?: 0) > 0
        val hasWebSearchCall =
            response.output.any { item ->
                item.type == "web_search_call" &&
                    !item.status.equals("failed", ignoreCase = true) &&
                    !item.kind.equals("read_link", ignoreCase = true)
            }
        val hasUrlCitation =
            response.output
                .flatMap { it.content }
                .flatMap { it.annotations }
                .any { it.type == "url_citation" && !it.url.isNullOrBlank() }
        return hasServerToolSearch || hasWebSearchCall || hasUrlCitation
    }

    internal fun evaluateWebSearchTestResponse(body: OpenAiResponsesResponse): ApiResult<Unit> {
        if (body.status.equals("failed", ignoreCase = true) || body.error != null) {
            return ApiResult.BizError(Exception(body.error?.message ?: "Response failed"))
        }
        val reply = extractResponsesReply(body)
        if (reply.isBlank()) {
            val errorMsg =
                body.incompleteDetails?.reason?.let { "Response incomplete: $it" }
                    ?: "No output text returned from Responses API"
            return ApiResult.BizError(Exception(errorMsg))
        }
        if (!hasExecutedWebSearch(body)) {
            return ApiResult.BizError(Exception("Model replied without executing web search"))
        }
        return ApiResult.Success(Unit)
    }

    internal fun buildResponsesRequest(
        model: String,
        prompt: String,
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        history: List<me.ash.reader.domain.model.ai.AiChatMessage>,
        userQuestion: String,
        baseUrl: String = "",
        reasoning: ResponseReasoningConfig? = null,
        articlePublishedAt: String? = null,
        webSearchEnabled: Boolean = true,
        thinkingEnabled: Boolean = true,
        stream: Boolean? = null,
        maxArticleChars: Int = MAX_AI_CHAT_ARTICLE_CHARS,
        isPlainTextContext: Boolean = false,
    ): OpenAiResponsesRequest =
        OpenAiResponsesRequest(
            model = model,
            instructions =
                buildResponsesInstructions(
                    prompt = prompt,
                    hasSelectedSnippet = !selectedSnippet.isNullOrBlank(),
                    includeFullContent = includeFullContent,
                    webSearchEnabled = webSearchEnabled,
                ),
            input =
                buildResponsesInputMessages(
                    articleTitle = articleTitle,
                    feedName = feedName,
                    articleLink = articleLink,
                    articlePublishedAt = articlePublishedAt,
                    articleContent = articleContent,
                    includeFullContent = includeFullContent,
                    selectedSnippet = selectedSnippet,
                    history = history,
                    userQuestion = userQuestion,
                    maxArticleChars = maxArticleChars,
                    isPlainTextContext = isPlainTextContext,
                ),
            tools =
                if (webSearchEnabled) {
                    resolveWebSearchTools(baseUrl = baseUrl, model = model)
                } else {
                    emptyList()
                },
            toolChoice = if (webSearchEnabled) "auto" else null,
            reasoning =
                reasoning
                    ?: resolveChatResponsesReasoning(
                        baseUrl = baseUrl,
                        thinkingEnabled = thinkingEnabled,
                    ),
            stream = stream,
        )

    internal fun buildWebSearchTestRequest(
        model: String,
        baseUrl: String = "",
    ): OpenAiResponsesRequest =
        buildResponsesRequest(
            model = model,
            prompt = "请用简体中文直接回答。",
            articleTitle = "联网搜索测试",
            feedName = "ReadYouAI",
            articleLink = null,
            articleContent = "",
            includeFullContent = false,
            selectedSnippet = null,
            history = emptyList(),
            userQuestion = "请联网搜索“今天北京天气”，并用一句话回答搜索是否成功。",
            baseUrl = baseUrl,
            reasoning = resolveWebSearchTestReasoning(baseUrl),
        )

    internal fun extractResponsesReply(response: OpenAiResponsesResponse): String {
        val directText = response.outputText.orEmpty().trim()
        val outputText =
            directText.ifBlank {
                response.output
                    .flatMap { it.content }
                    .filter { it.type == "output_text" }
                    .mapNotNull { it.text?.trim()?.takeIf { text -> text.isNotBlank() } }
                    .joinToString("\n\n")
            }.trim()
        if (outputText.isBlank()) {
            return ""
        }

        val sourceTitlesByUrl =
            response.output
                .mapNotNull { it.action?.sources }
                .flatten()
                .mapNotNull { source ->
                    val url = source.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val title = source.title?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    url to title
                }
                .toMap()

        val sources =
            response.output
                .flatMap { it.content }
                .flatMap { it.annotations }
                .filter { it.type == "url_citation" && !it.url.isNullOrBlank() }
                .map { annotation ->
                    if (annotation.title.isNullOrBlank()) {
                        annotation.copy(title = sourceTitlesByUrl[annotation.url])
                    } else {
                        annotation
                    }
                }
                .distinctBy { it.url }
                .take(MAX_WEB_SEARCH_SOURCES)

        return appendWebSearchSources(outputText, sources)
    }

    internal fun parseResponsesBody(rawBody: String): OpenAiResponsesResponse {
        val trimmed = rawBody.trim()
        if (
            !trimmed.startsWith("event:") &&
                !trimmed.startsWith("data:") &&
                !trimmed.startsWith(":")
        ) {
            return runCatching { gson.fromJson(trimmed, OpenAiResponsesResponse::class.java) }
                .getOrNull()
                ?: OpenAiResponsesResponse(
                    error = OpenAiResponseError(
                        message = "Invalid JSON response returned from Responses API"
                    )
                )
        }

        var finalResponse: OpenAiResponsesResponse? = null
        trimmed.lineSequence()
            .filter { it.startsWith("data:") }
            .map { it.removePrefix("data:").trim() }
            .filter { it.isNotBlank() && it != "[DONE]" }
            .forEach { data ->
                parseResponseEventData(data)?.let { parsed ->
                    if (
                        parsed.output.isNotEmpty() ||
                            parsed.status == "completed" ||
                            parsed.status == "failed" ||
                            parsed.status == "incomplete"
                    ) {
                        finalResponse = parsed
                    }
                }
            }
        return finalResponse ?: OpenAiResponsesResponse(
            error = OpenAiResponseError(
                message = "No completed response event returned from Responses API stream"
            )
        )
    }

    private fun parseResponseEventData(data: String): OpenAiResponsesResponse? =
        runCatching {
            val element = JsonParser.parseString(data)
            val responseElement =
                element.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?.get("response")
                    ?: element
            gson.fromJson(responseElement, OpenAiResponsesResponse::class.java)
        }.getOrNull()

    internal fun buildRequestMessages(
        prompt: String,
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        history: List<me.ash.reader.domain.model.ai.AiChatMessage>,
        userQuestion: String,
        articlePublishedAt: String? = null,
        maxArticleChars: Int = MAX_AI_CHAT_ARTICLE_CHARS,
        isPlainTextContext: Boolean = false,
    ): List<ChatMessage> =
        buildList {
            add(
                ChatMessage(
                    role = "system",
                    content =
                        buildSystemPrompt(
                            prompt = prompt,
                            hasSelectedSnippet = !selectedSnippet.isNullOrBlank(),
                            includeFullContent = includeFullContent,
                        ),
                )
            )
            add(
                ChatMessage(
                    role = "user",
                    content = buildContextMessage(
                        articleTitle = articleTitle,
                        feedName = feedName,
                        articleLink = articleLink,
                        articlePublishedAt = articlePublishedAt,
                        articleContent = articleContent,
                        includeFullContent = includeFullContent,
                        selectedSnippet = selectedSnippet,
                        maxArticleChars = maxArticleChars,
                        isPlainTextContext = isPlainTextContext,
                    ),
                )
            )
            history.takeLast(8).forEach { message ->
                add(ChatMessage(role = message.role, content = message.content))
            }
            add(ChatMessage(role = "user", content = userQuestion))
        }

    private fun buildResponsesInstructions(
        prompt: String,
        hasSelectedSnippet: Boolean,
        includeFullContent: Boolean,
        webSearchEnabled: Boolean = true,
    ): String =
        buildString {
            append(
                buildSystemPrompt(
                    prompt = prompt,
                    hasSelectedSnippet = hasSelectedSnippet,
                    includeFullContent = includeFullContent,
                )
            )
            if (webSearchEnabled) {
                appendLine()
                appendLine("- 用户要求联网、搜索、查询最新信息或外部事实核对时，必须使用联网搜索工具")
                appendLine("- 如果无法完成联网搜索，明确说明无法联网验证，不要用普通回答伪装成搜索结果")
                appendLine("- 使用搜索结果时，优先引用可靠来源，并避免把搜索信息和文章原文混淆")
            }
        }.trim()

    internal fun buildSystemPrompt(
        prompt: String,
        hasSelectedSnippet: Boolean,
        includeFullContent: Boolean,
    ): String =
        buildString {
            appendLine(prompt.trim())
            appendLine()
            appendLine("补充要求：")
            appendLine("- 优先直接回答用户当前问题")
            if (hasSelectedSnippet) {
                appendLine("- 如果提供了用户当前选中的内容，优先围绕选中内容回答")
            }
            if (includeFullContent) {
                appendLine("- 如果提供了文章全文，可将全文作为背景参考，但不要偏离当前问题")
            }
            appendLine("- 不确定时明确说明，不要编造")
        }.trim()

    private fun buildResponsesInputMessages(
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articlePublishedAt: String? = null,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        history: List<me.ash.reader.domain.model.ai.AiChatMessage>,
        userQuestion: String,
        maxArticleChars: Int = MAX_AI_CHAT_ARTICLE_CHARS,
        isPlainTextContext: Boolean = false,
    ): List<ResponseInputMessage> =
        buildList {
            add(
                ResponseInputMessage(
                    role = "user",
                    content = buildContextMessage(
                        articleTitle = articleTitle,
                        feedName = feedName,
                        articleLink = articleLink,
                        articlePublishedAt = articlePublishedAt,
                        articleContent = articleContent,
                        includeFullContent = includeFullContent,
                        selectedSnippet = selectedSnippet,
                        maxArticleChars = maxArticleChars,
                        isPlainTextContext = isPlainTextContext,
                    ),
                )
            )
            history.takeLast(8).forEach { message ->
                add(ResponseInputMessage(role = message.role, content = message.content))
            }
            add(ResponseInputMessage(role = "user", content = userQuestion))
        }

    private fun appendWebSearchSources(
        text: String,
        sources: List<ResponseOutputAnnotation>,
    ): String {
        if (sources.isEmpty()) {
            return text
        }

        val sourceLines =
            sources.mapIndexed { index, source ->
                val url = source.url.orEmpty()
                val title = source.title?.takeIf { it.isNotBlank() } ?: url
                "${index + 1}. [${escapeMarkdownLinkLabel(title)}](${escapeMarkdownUrl(url)})"
            }
        return buildString {
            append(text.trim())
            appendLine()
            appendLine()
            appendLine("来源：")
            append(sourceLines.joinToString("\n"))
        }
    }

    private fun escapeMarkdownLinkLabel(text: String): String =
        text.replace("[", "\\[").replace("]", "\\]")

    private fun escapeMarkdownUrl(url: String): String =
        url.replace(" ", "%20").replace(")", "%29")

    internal fun extractAiChatPlainText(
        rawContent: String,
        maxChars: Int = MAX_AI_CHAT_ARTICLE_CHARS,
        isPlainTextContext: Boolean = false,
    ): String {
        if (rawContent.isBlank()) return ""
        val normalized =
            if (!isPlainTextContext && HTML_TAG_REGEX.containsMatchIn(rawContent)) {
                val document = Jsoup.parseBodyFragment(rawContent)
                document.select("script, style, noscript, iframe, svg").remove()
                val out = StringBuilder()
                var preDepth = 0
                NodeTraversor.traverse(
                    object : NodeVisitor {
                        override fun head(node: Node, depth: Int) {
                            when {
                                node is TextNode -> {
                                    val text =
                                        if (preDepth > 0) {
                                            node.wholeText
                                        } else {
                                            node.text().replace(INLINE_WHITESPACE_REGEX, " ")
                                        }
                                    if (text.isNotEmpty()) {
                                        if (
                                            preDepth == 0 &&
                                                out.isNotEmpty() &&
                                                out.last() == '\n'
                                        ) {
                                            out.append(text.trimStart())
                                        } else {
                                            out.append(text)
                                        }
                                    }
                                }

                                node.nodeName() == "pre" -> {
                                    preDepth += 1
                                    appendNewlineIfNeeded(out)
                                }

                                node.nodeName() == "br" -> out.append('\n')
                                node.nodeName() == "li" -> {
                                    appendNewlineIfNeeded(out)
                                    out.append("- ")
                                }

                                node.nodeName() in BLOCK_NEWLINE_TAGS -> {
                                    appendNewlineIfNeeded(out)
                                }
                            }
                        }

                        override fun tail(node: Node, depth: Int) {
                            when (node.nodeName()) {
                                "pre" -> {
                                    preDepth = (preDepth - 1).coerceAtLeast(0)
                                    appendNewlineIfNeeded(out, double = true)
                                }

                                "p", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote" -> {
                                    appendNewlineIfNeeded(out, double = true)
                                }

                                in BLOCK_NEWLINE_TAGS -> {
                                    appendNewlineIfNeeded(out)
                                }
                            }
                        }
                    },
                    document.body(),
                )
                out.toString()
                    .replace("\r\n", "\n")
                    .replace(EXCESS_NEWLINES_REGEX, "\n\n")
                    .trim()
            } else {
                rawContent
                    .replace("\r\n", "\n")
                    .replace(EXCESS_NEWLINES_REGEX, "\n\n")
                    .trim()
            }
        val effectiveMax = maxChars.coerceAtLeast(1)
        return if (normalized.length > effectiveMax) {
            normalized.take(effectiveMax) + "\n\n[文章内容过长，已截断]"
        } else {
            normalized
        }
    }

    private fun appendNewlineIfNeeded(out: StringBuilder, double: Boolean = false) {
        if (out.isEmpty()) return
        val trailingNewlines =
            if (out.endsWith("\n\n")) 2 else if (out.endsWith("\n")) 1 else 0
        val target = if (double) 2 else 1
        repeat((target - trailingNewlines).coerceAtLeast(0)) {
            out.append('\n')
        }
    }

    internal fun buildContextMessage(
        articleTitle: String,
        feedName: String,
        articleLink: String?,
        articleContent: String,
        includeFullContent: Boolean,
        selectedSnippet: String?,
        articlePublishedAt: String? = null,
        maxArticleChars: Int = MAX_AI_CHAT_ARTICLE_CHARS,
        isPlainTextContext: Boolean = false,
    ): String = buildString {
        appendLine("[Article]")
        appendLine("Title: $articleTitle")
        appendLine("Source: $feedName")
        if (!articlePublishedAt.isNullOrBlank()) {
            appendLine("Published: $articlePublishedAt")
        }
        if (!articleLink.isNullOrBlank()) {
            appendLine("Link: $articleLink")
        }
        if (!selectedSnippet.isNullOrBlank()) {
            appendLine()
            appendLine("[Selected Text]")
            appendLine(selectedSnippet)
        }
        if (includeFullContent) {
            val cleanedContent =
                extractAiChatPlainText(
                    rawContent = articleContent,
                    maxChars = maxArticleChars,
                    isPlainTextContext = isPlainTextContext,
                )
            if (cleanedContent.isNotBlank()) {
                appendLine()
                appendLine("[Full Content]")
                appendLine(cleanedContent)
            }
        }
    }

    private companion object {
        val gson = Gson()
        val HTML_TAG_REGEX = Regex("</?[a-zA-Z][^>]*>")
        val INLINE_WHITESPACE_REGEX = Regex("\\s+")
        val EXCESS_NEWLINES_REGEX = Regex("\\n{3,}")
        val BLOCK_NEWLINE_TAGS =
            setOf(
                "p", "div", "section", "article", "header", "footer",
                "h1", "h2", "h3", "h4", "h5", "h6",
                "blockquote", "tr", "ul", "ol", "li", "hr",
            )
        const val AI_CHAT_RESPONSES_TIMEOUT_SECONDS = 120L
        const val AI_CHAT_RESPONSES_CALL_TIMEOUT_SECONDS = 240L
        const val AI_CHAT_NON_THINKING_MAX_TOKENS = 4096
        const val AI_WEB_SEARCH_TEST_TIMEOUT_SECONDS = 45L
        const val MAX_WEB_SEARCH_SOURCES = 8
        const val MAX_AI_CHAT_ARTICLE_CHARS = 24_000
        const val STREAM_EMIT_INTERVAL_MS = 60L
        const val WEB_SEARCH_TOOL_TYPE = "web_search"
        const val DEEPSEEK_WEB_SEARCH_TOOL_TYPE = "deepseek_web_search"
        const val DEEPSEEK_READ_URL_TOOL_TYPE = "deepseek_read_url"
    }
}
