package me.ash.reader.domain.repository

import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.ui.page.home.reading.TranslationSourceBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleTranslationPayloadTest {

    @Test
    fun decodesJsonCodeFencePayloadWhenAllIdsArePresent() {
        val result = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent =
                """
                ```json
                [
                  {"id":"paragraph_1","translatedText":"第一段"},
                  {"id":"paragraph_2","translatedText":"第二段"}
                ]
                ```
                """.trimIndent(),
            expectedIds = setOf("paragraph_1", "paragraph_2"),
        )

        assertTrue(result is ApiResult.Success)
        result as ApiResult.Success
        assertEquals("第一段", result.data.first().translatedText)
    }

    @Test
    fun stripsThinkTagsBeforeJsonArrayAndFencedJson() {
        val plainResult = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent =
                """
                <think>
                Let me carefully translate these paragraphs into Chinese.
                </think>
                [{"id":"p1","translatedText":"译文一"}]
                """.trimIndent(),
            expectedIds = setOf("p1"),
        )
        assertTrue(plainResult is ApiResult.Success)
        assertEquals("译文一", (plainResult as ApiResult.Success).data.single().translatedText)

        val fencedResult = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent =
                """
                <THINK>reasoning here</THINK>
                ```json
                [{"id":"p1","translatedText":"译文二"}]
                ```
                """.trimIndent(),
            expectedIds = setOf("p1"),
        )
        assertTrue(fencedResult is ApiResult.Success)
        assertEquals("译文二", (fencedResult as ApiResult.Success).data.single().translatedText)
    }

    @Test
    fun extractsJsonArrayFromLeadingAndTrailingExplanationText() {
        val fencedWithProse = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent =
                """
                以下是翻译结果：
                ```json
                [{"id":"p1","translatedText":"第一段"},{"id":"p2","translatedText":"第二段"}]
                ```
                希望这对你有帮助。
                """.trimIndent(),
            expectedIds = setOf("p1", "p2"),
        )
        assertTrue(fencedWithProse is ApiResult.Success)
        assertEquals(2, (fencedWithProse as ApiResult.Success).data.size)

        val rawWithProse = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent = "[note] Result: [{\"id\":\"p1\",\"translatedText\":\"正文\"}] done.",
            expectedIds = setOf("p1"),
        )
        assertTrue(rawWithProse is ApiResult.Success)
        assertEquals("正文", (rawWithProse as ApiResult.Success).data.single().translatedText)
    }

    @Test
    fun extractsArrayFromWrappedJsonObject() {
        val result = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent =
                """
                {"translations":[{"id":"p1","translatedText":"第一段"},{"id":"p2","translatedText":"第二段"}]}
                """.trimIndent(),
            expectedIds = setOf("p1", "p2"),
        )

        assertTrue(result is ApiResult.Success)
        assertEquals(
            listOf("第一段", "第二段"),
            (result as ApiResult.Success).data.map { it.translatedText },
        )
    }

    @Test
    fun acceptsSingleObjectForSingleExpectedId() {
        val result = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent = """{"id":"p1","translatedText":"单独段落"}""",
            expectedIds = setOf("p1"),
        )

        assertTrue(result is ApiResult.Success)
        assertEquals("单独段落", (result as ApiResult.Success).data.single().translatedText)
    }

    @Test
    fun supportsTranslatedTextAliasAndHandlesNullFieldsSafely() {
        val result = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent =
                """
                [
                  {"id":"p1","translated_text":"别名译文"},
                  {"id":null,"translatedText":"跳过"},
                  {"id":"p2","translatedText":null}
                ]
                """.trimIndent(),
            expectedIds = setOf("p1", "p2"),
        )

        assertTrue(result is ApiResult.BizError)
        val outcome = ArticleTranslationPayloadCodec.decodeTranslatedBlocksDetailed(
            rawContent =
                """
                [
                  {"id":"p1","translated_text":"别名译文"},
                  {"id":null,"translatedText":"跳过"},
                  {"id":"p2","translatedText":null}
                ]
                """.trimIndent(),
            expectedIds = setOf("p1", "p2"),
        )
        assertEquals(listOf(TranslatedArticleBlock("p1", "别名译文")), outcome.matched)
        assertEquals(setOf("p2"), outcome.missingIds)
        assertNotNull(outcome.error)
    }

    @Test
    fun rejectsPayloadWhenIdsAreMissing() {
        val result = ArticleTranslationPayloadCodec.decodeTranslatedBlocks(
            rawContent = """[{"id":"paragraph_1","translatedText":"第一段"}]""",
            expectedIds = setOf("paragraph_1", "paragraph_2"),
        )

        assertTrue(result is ApiResult.BizError)
    }

    @Test
    fun decodeDetailedReturnsMatchedSubsetAndMissingIds() {
        val outcome = ArticleTranslationPayloadCodec.decodeTranslatedBlocksDetailed(
            rawContent = """[{"id":"paragraph_1","translatedText":"第一段"}]""",
            expectedIds = setOf("paragraph_1", "paragraph_2"),
        )

        assertEquals(listOf(TranslatedArticleBlock("paragraph_1", "第一段")), outcome.matched)
        assertEquals(setOf("paragraph_2"), outcome.missingIds)
        assertNotNull(outcome.error)
    }

    @Test
    fun chunksLongSourceBlocksIntoMultipleRequests() {
        val blocks =
            listOf(
                TranslationSourceBlock("paragraph_1", "paragraph", "a".repeat(700)),
                TranslationSourceBlock("paragraph_2", "paragraph", "b".repeat(700)),
                TranslationSourceBlock("paragraph_3", "paragraph", "c".repeat(700)),
            )

        val chunks =
            TranslationRequestChunker.chunk(
                blocks,
                maxPayloadChars = 10000,
                maxEstimatedOutputTokens = 500,
            )

        assertEquals(3, chunks.sumOf { it.size })
        assertTrue(chunks.size > 1)
        assertEquals(listOf("paragraph_1"), chunks.first().map { it.id })
    }
}
