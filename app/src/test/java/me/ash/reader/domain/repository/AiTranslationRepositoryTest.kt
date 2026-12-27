package me.ash.reader.domain.repository

import java.net.ServerSocket
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.ui.page.home.reading.TranslationSourceBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiTranslationRepositoryTest {

    private val repository = AiTranslationRepository()

    @Test
    fun buildTranslationMessages_elevatesCustomPromptToSystemWithoutHardcodedLanguage() {
        val messages =
            repository.buildTranslationMessages(
                prompt = "Translate into natural English while preserving technical terms.",
                payloadJson = """[{"id":"p1","type":"paragraph","text":"你好"}]""",
            )

        val systemPrompt = messages.first().content
        val userPrompt = messages.last().content
        assertTrue(systemPrompt.contains("只返回 JSON"))
        assertTrue(systemPrompt.contains("translatedText"))
        assertTrue(systemPrompt.contains("翻译要求（请严格遵守）："))
        assertTrue(systemPrompt.contains("Translate into natural English while preserving technical terms."))
        assertFalse(systemPrompt.contains("translatedText 必须是简体中文"))
        assertTrue(userPrompt.contains("待翻译内容（JSON）："))
        assertTrue(userPrompt.contains("""[{"id":"p1","type":"paragraph","text":"你好"}]"""))
        assertFalse(userPrompt.contains("翻译要求："))
    }

    @Test
    fun buildTranslationThinkingConfig_disablesThinkingForSupportedProviders() {
        assertEquals(
            "disabled",
            repository.buildTranslationThinkingConfig("https://api.deepseek.com/v1")?.type,
        )
        assertEquals(
            "disabled",
            repository.buildTranslationThinkingConfig("https://ark.cn-beijing.volces.com/api/v3")?.type,
        )
        assertEquals(
            "disabled",
            repository.buildTranslationThinkingConfig("https://open.bigmodel.cn/api/paas/v4")?.type,
        )
        assertEquals(
            "disabled",
            repository.buildTranslationThinkingConfig("https://api.moonshot.cn/v1")?.type,
        )
        assertNull(repository.buildTranslationThinkingConfig("https://api.openai.com/v1"))
        assertNull(repository.buildTranslationThinkingConfig("https://example.com/v1"))
    }

    @Test
    fun buildTranslationEnableThinking_setsFalseForDashScopeAndSiliconFlow() {
        assertEquals(
            false,
            repository.buildTranslationEnableThinking("https://dashscope.aliyuncs.com/compatible-mode/v1"),
        )
        assertEquals(
            false,
            repository.buildTranslationEnableThinking("https://api.siliconflow.cn/v1"),
        )
        assertNull(repository.buildTranslationEnableThinking("https://api.openai.com/v1"))
        assertNull(repository.buildTranslationEnableThinking("https://api.deepseek.com/v1"))
    }

    @Test
    fun translateBlocks_rethrowsCancellationException() = runBlocking {
        ServerSocket(0).use { server ->
            val accepted = CompletableDeferred<Unit>()
            val serverJob =
                launch(Dispatchers.IO) {
                    runCatching {
                        server.accept().use {
                            accepted.complete(Unit)
                            Thread.sleep(5_000L)
                        }
                    }
                }
            var returnedResult: ApiResult<List<TranslatedArticleBlock>>? = null
            val requestJob =
                launch(Dispatchers.IO) {
                    returnedResult =
                        repository.translateBlocks(
                            baseUrl = "http://127.0.0.1:${server.localPort}/v1",
                            apiKey = "test-key",
                            model = "test-model",
                            prompt = "翻译",
                            sourceBlocks = listOf(TranslationSourceBlock("p1", "paragraph", "Hello")),
                        )
                }
            withTimeout(2_000L) { accepted.await() }
            requestJob.cancel()
            requestJob.join()
            serverJob.cancel()
            assertTrue(requestJob.isCancelled)
            assertNull(returnedResult)
        }
    }

    @Test
    fun translateChunkWithRecovery_reRequestsOnlyMissingIdsAndPreservesOrder() = runBlocking {
        val requestedIdBatches = mutableListOf<List<String>>()
        val chunk =
            listOf(
                TranslationSourceBlock("p1", "paragraph", "One"),
                TranslationSourceBlock("p2", "paragraph", "Two"),
                TranslationSourceBlock("p3", "paragraph", "Three"),
            )

        val result =
            repository.translateChunkWithRecovery(chunk) { requestChunk ->
                val ids = requestChunk.map { it.id }
                requestedIdBatches += ids
                when (ids) {
                    listOf("p1", "p2", "p3") ->
                        ApiResult.Success(
                            """[{"id":"p1","translatedText":"一"},{"id":"p3","translatedText":"三"}]"""
                        )
                    listOf("p2") ->
                        ApiResult.Success("""[{"id":"p2","translatedText":"二"}]""")
                    else -> ApiResult.BizError(Exception("unexpected ids: $ids"))
                }
            }

        assertTrue(result is ApiResult.Success)
        assertEquals(listOf(listOf("p1", "p2", "p3"), listOf("p2")), requestedIdBatches)
        assertEquals(
            listOf(
                TranslatedArticleBlock("p1", "一"),
                TranslatedArticleBlock("p2", "二"),
                TranslatedArticleBlock("p3", "三"),
            ),
            (result as ApiResult.Success).data,
        )
    }

    @Test
    fun translateChunkWithRecovery_splitsMalformedMultiBlockChunk() = runBlocking {
        val requestedIdBatches = mutableListOf<List<String>>()
        val chunk =
            listOf(
                TranslationSourceBlock("p1", "paragraph", "One"),
                TranslationSourceBlock("p2", "paragraph", "Two"),
            )

        val result =
            repository.translateChunkWithRecovery(chunk) { requestChunk ->
                val ids = requestChunk.map { it.id }
                requestedIdBatches += ids
                when (ids) {
                    listOf("p1", "p2") -> ApiResult.Success("not valid json at all")
                    listOf("p1") -> ApiResult.Success("""[{"id":"p1","translatedText":"一"}]""")
                    listOf("p2") -> ApiResult.Success("""[{"id":"p2","translatedText":"二"}]""")
                    else -> ApiResult.BizError(Exception("unexpected ids: $ids"))
                }
            }

        assertTrue(result is ApiResult.Success)
        assertEquals(
            listOf(listOf("p1", "p2"), listOf("p1"), listOf("p2")),
            requestedIdBatches,
        )
        assertEquals(
            listOf(
                TranslatedArticleBlock("p1", "一"),
                TranslatedArticleBlock("p2", "二"),
            ),
            (result as ApiResult.Success).data,
        )
    }
}
