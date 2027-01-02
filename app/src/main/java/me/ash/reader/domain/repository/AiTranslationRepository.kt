package me.ash.reader.domain.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import me.ash.reader.infrastructure.android.AiUsageFeature
import me.ash.reader.infrastructure.android.AiUsageStatsStore
import me.ash.reader.infrastructure.android.estimateTokensFromText
import me.ash.reader.infrastructure.android.resolveLlmUsageProvider
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.infrastructure.net.openai.ChatCompletionRequest
import me.ash.reader.infrastructure.net.openai.ChatMessage
import me.ash.reader.infrastructure.net.openai.ChatThinkingConfig
import me.ash.reader.infrastructure.net.openai.OpenAiApiService
import me.ash.reader.infrastructure.net.openai.resolveDisabledEnableThinking
import me.ash.reader.infrastructure.net.openai.resolveDisabledThinkingConfig
import me.ash.reader.ui.page.home.reading.TranslationSourceBlock
import timber.log.Timber

@Singleton
class AiTranslationRepository {
    private val usageStatsStore: AiUsageStatsStore?

    @Inject
    constructor(usageStatsStore: AiUsageStatsStore) {
        this.usageStatsStore = usageStatsStore
    }

    constructor() {
        this.usageStatsStore = null
    }

    suspend fun translateBlocks(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        sourceBlocks: List<TranslationSourceBlock>,
    ): ApiResult<List<TranslatedArticleBlock>> {
        return try {
            val service =
                OpenAiApiService.getInstance(
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    timeoutSeconds = TRANSLATION_TIMEOUT_SECONDS,
                    callTimeoutSeconds = TRANSLATION_TIMEOUT_SECONDS,
                    connectTimeoutSeconds = 15L,
                    retryOnConnectionFailure = false,
                )
            var thinkingConfig = buildTranslationThinkingConfig(baseUrl)
            var enableThinking = buildTranslationEnableThinking(baseUrl)
            val translatedBlocks = mutableListOf<TranslatedArticleBlock>()
            val chunks = TranslationRequestChunker.chunk(sourceBlocks)

            for (chunk in chunks) {
                when (
                    val chunkResult =
                        translateChunkWithRecovery(
                            chunk = chunk,
                            requestRaw = { requestChunk ->
                                requestRawCompletion(
                                    service = service,
                                    baseUrl = baseUrl,
                                    model = model,
                                    prompt = prompt,
                                    chunk = requestChunk,
                                    thinkingConfig = thinkingConfig,
                                    enableThinking = enableThinking,
                                    onThinkingParamsRejected = {
                                        thinkingConfig = null
                                        enableThinking = null
                                    },
                                )
                            },
                        )
                ) {
                    is ApiResult.Success -> translatedBlocks += chunkResult.data
                    is ApiResult.BizError -> return chunkResult
                    is ApiResult.NetworkError -> return chunkResult
                    is ApiResult.UnknownError -> return chunkResult
                }
            }

            ApiResult.Success(translatedBlocks)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            ApiResult.NetworkError(error)
        }
    }

    private suspend fun requestRawCompletion(
        service: OpenAiApiService,
        baseUrl: String = "",
        model: String,
        prompt: String,
        chunk: List<TranslationSourceBlock>,
        thinkingConfig: ChatThinkingConfig?,
        enableThinking: Boolean?,
        onThinkingParamsRejected: () -> Unit = {},
    ): ApiResult<String> {
        val payloadJson = ArticleTranslationPayloadCodec.encodeSourceBlocks(chunk)
        val messages = buildTranslationMessages(prompt = prompt, payloadJson = payloadJson)
        var response =
            service.createChatCompletion(
                ChatCompletionRequest(
                    model = model,
                    messages = messages,
                    temperature = 0.2,
                    maxTokens = TRANSLATION_MAX_TOKENS,
                    thinking = thinkingConfig,
                    enableThinking = enableThinking,
                )
            )
        if (
            !response.isSuccessful &&
                response.code() in setOf(400, 422) &&
                (thinkingConfig != null || enableThinking != null)
        ) {
            Timber.tag(TAG).w(
                "Translation request returned HTTP %d with thinking disabled; retrying without thinking params",
                response.code(),
            )
            onThinkingParamsRejected()
            response =
                service.createChatCompletion(
                    ChatCompletionRequest(
                        model = model,
                        messages = messages,
                        temperature = 0.2,
                        maxTokens = TRANSLATION_MAX_TOKENS,
                        thinking = null,
                        enableThinking = null,
                    )
                )
        }
        if (!response.isSuccessful || response.body() == null) {
            val errorMsg = response.errorBody()?.string()?.takeIf { it.isNotBlank() } ?: "HTTP ${response.code()}"
            return ApiResult.BizError(Exception(errorMsg))
        }
        val body = response.body()!!
        val content: String? = body.choices.firstOrNull()?.message?.content
        val usage = body.usage
        usageStatsStore?.let { store ->
            val provider = resolveLlmUsageProvider(baseUrl)
            val estPrompt = estimateTokensFromText(messages.joinToString("\n") { it.content })
            val estCompletion = estimateTokensFromText(content.orEmpty())
            when {
                usage != null && (usage.promptTokens > 0 || usage.completionTokens > 0) -> {
                    store.recordLlmUsage(
                        feature = AiUsageFeature.TRANSLATION,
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
                        feature = AiUsageFeature.TRANSLATION,
                        model = model,
                        promptTokens = p,
                        completionTokens = c,
                        isEstimated = true,
                        provider = provider,
                    )
                }
                else -> {
                    store.recordLlmUsage(
                        feature = AiUsageFeature.TRANSLATION,
                        model = model,
                        promptTokens = estPrompt,
                        completionTokens = estCompletion,
                        isEstimated = true,
                        provider = provider,
                    )
                }
            }
        }
        if (content.isNullOrBlank()) {
            return ApiResult.BizError(Exception("No translation content returned from API"))
        }
        return ApiResult.Success(content)
    }

    internal suspend fun translateChunkWithRecovery(
        chunk: List<TranslationSourceBlock>,
        requestRaw: suspend (List<TranslationSourceBlock>) -> ApiResult<String>,
    ): ApiResult<List<TranslatedArticleBlock>> {
        if (chunk.isEmpty()) return ApiResult.Success(emptyList())
        val rawResult = requestRaw(chunk)
        val rawContent =
            when (rawResult) {
                is ApiResult.Success -> rawResult.data
                is ApiResult.BizError -> return rawResult
                is ApiResult.NetworkError -> return rawResult
                is ApiResult.UnknownError -> return rawResult
            }
        val expectedIds = chunk.map { it.id }.toSet()
        val outcome =
            ArticleTranslationPayloadCodec.decodeTranslatedBlocksDetailed(
                rawContent = rawContent,
                expectedIds = expectedIds,
            )
        if (outcome.error == null) {
            return ApiResult.Success(orderBlocks(chunk, outcome.matched))
        }
        if (outcome.matched.isNotEmpty() && outcome.missingIds.size < chunk.size) {
            val missingChunk = chunk.filter { it.id in outcome.missingIds }
            return when (val recovery = translateChunkWithRecovery(missingChunk, requestRaw)) {
                is ApiResult.Success ->
                    ApiResult.Success(orderBlocks(chunk, outcome.matched + recovery.data))
                is ApiResult.BizError -> recovery
                is ApiResult.NetworkError -> recovery
                is ApiResult.UnknownError -> recovery
            }
        }
        if (chunk.size > 1) {
            val mid = chunk.size / 2
            val left =
                when (val result = translateChunkWithRecovery(chunk.subList(0, mid), requestRaw)) {
                    is ApiResult.Success -> result.data
                    is ApiResult.BizError -> return result
                    is ApiResult.NetworkError -> return result
                    is ApiResult.UnknownError -> return result
                }
            val right =
                when (val result = translateChunkWithRecovery(chunk.subList(mid, chunk.size), requestRaw)) {
                    is ApiResult.Success -> result.data
                    is ApiResult.BizError -> return result
                    is ApiResult.NetworkError -> return result
                    is ApiResult.UnknownError -> return result
                }
            return ApiResult.Success(left + right)
        }
        val retryResult = requestRaw(chunk)
        val retryContent =
            when (retryResult) {
                is ApiResult.Success -> retryResult.data
                is ApiResult.BizError -> return retryResult
                is ApiResult.NetworkError -> return retryResult
                is ApiResult.UnknownError -> return retryResult
            }
        val retryOutcome =
            ArticleTranslationPayloadCodec.decodeTranslatedBlocksDetailed(
                rawContent = retryContent,
                expectedIds = expectedIds,
            )
        return retryOutcome.error ?: ApiResult.Success(orderBlocks(chunk, retryOutcome.matched))
    }

    private fun orderBlocks(
        chunk: List<TranslationSourceBlock>,
        blocks: List<TranslatedArticleBlock>,
    ): List<TranslatedArticleBlock> {
        val byId = blocks.associateBy { it.id }
        return chunk.mapNotNull { byId[it.id] }
    }

    internal fun buildTranslationThinkingConfig(baseUrl: String): ChatThinkingConfig? =
        resolveDisabledThinkingConfig(baseUrl)

    internal fun buildTranslationEnableThinking(baseUrl: String): Boolean? =
        resolveDisabledEnableThinking(baseUrl)

    internal fun buildTranslationMessages(
        prompt: String,
        payloadJson: String,
    ): List<ChatMessage> =
        listOf(
            ChatMessage(
                role = "system",
                content =
                    """
                    你是一个翻译结果生成器。

                    翻译要求（请严格遵守）：
                    ${prompt.trim()}

                    输出格式要求（系统约束，不可忽略）：
                    - 只返回 JSON，不要返回代码块、说明、前言或额外文字
                    - 输入是一个 JSON 数组
                    - 保留每一项的 id
                    - 保持原有顺序
                    - 不要遗漏任何一项
                    - 不要总结，不要改写为提纲
                    - 为每一项填写 translatedText 字段
                    """.trimIndent(),
            ),
            ChatMessage(
                role = "user",
                content =
                    """
                    待翻译内容（JSON）：
                    $payloadJson
                    """.trimIndent(),
            ),
        )

    private companion object {
        const val TAG = "AiTranslationRepo"
        const val TRANSLATION_TIMEOUT_SECONDS = 90L
        const val TRANSLATION_MAX_TOKENS = 2400
    }
}
