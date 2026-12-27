package me.ash.reader.domain.repository

import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import me.ash.reader.infrastructure.net.ApiResult
import me.ash.reader.ui.page.home.reading.TranslationSourceBlock

data class TranslatedArticleBlock(
    val id: String,
    val translatedText: String,
)

internal data class TranslationDecodeOutcome(
    val matched: List<TranslatedArticleBlock>,
    val missingIds: Set<String>,
    val error: ApiResult.BizError?,
)

object ArticleTranslationPayloadCodec {
    private val gson = Gson()
    private val thinkTagRegex = Regex("(?is)<think>.*?</think>")
    private val unclosedThinkTagRegex = Regex("(?is)<think>.*$")
    private val fencedCodeBlockRegex = Regex("(?is)```(?:json)?\\s*([\\s\\S]*?)```")
    private val wrapperArrayKeys = listOf("translations", "items", "blocks", "data", "result", "results")

    fun encodeSourceBlocks(sourceBlocks: List<TranslationSourceBlock>): String {
        return gson.toJson(sourceBlocks)
    }

    fun decodeTranslatedBlocks(
        rawContent: String?,
        expectedIds: Set<String>,
    ): ApiResult<List<TranslatedArticleBlock>> {
        val outcome = decodeTranslatedBlocksDetailed(rawContent = rawContent, expectedIds = expectedIds)
        return outcome.error ?: ApiResult.Success(outcome.matched)
    }

    internal fun decodeTranslatedBlocksDetailed(
        rawContent: String?,
        expectedIds: Set<String>,
    ): TranslationDecodeOutcome {
        if (rawContent.isNullOrBlank()) {
            return TranslationDecodeOutcome(
                matched = emptyList(),
                missingIds = expectedIds,
                error = ApiResult.BizError(Exception("No translation payload returned")),
            )
        }
        if (expectedIds.isEmpty()) {
            return TranslationDecodeOutcome(matched = emptyList(), missingIds = emptySet(), error = null)
        }

        val cleaned =
            rawContent
                .replace(thinkTagRegex, "")
                .replace(unclosedThinkTagRegex, "")
                .trim()
        if (cleaned.isEmpty()) {
            return TranslationDecodeOutcome(
                matched = emptyList(),
                missingIds = expectedIds,
                error = ApiResult.BizError(Exception("No translation payload returned")),
            )
        }

        val candidates = collectJsonCandidates(cleaned)
        var lastError: Throwable? = null
        var sawParsedArray = false

        for (candidate in candidates) {
            val parsed =
                try {
                    JsonParser.parseString(candidate)
                } catch (error: JsonParseException) {
                    lastError = error
                    continue
                } catch (error: IllegalStateException) {
                    lastError = error
                    continue
                }
            val objects = extractCandidateObjects(parsed, expectedIds) ?: continue
            sawParsedArray = true
            val matchedById = LinkedHashMap<String, TranslatedArticleBlock>()
            val seenBlankIds = mutableSetOf<String>()

            for (obj in objects) {
                val id = obj.readStringField("id")
                if (id.isEmpty() || id !in expectedIds) continue
                val translatedText =
                    obj.readStringField("translatedText", "translated_text", "translation", "text")
                if (translatedText.isBlank()) {
                    seenBlankIds += id
                } else {
                    matchedById[id] = TranslatedArticleBlock(id = id, translatedText = translatedText)
                }
            }

            if (matchedById.isEmpty() && seenBlankIds.isEmpty() && objects.isEmpty()) {
                continue
            }
            // If prose like "[note]" parsed as a JsonArray in lenient mode, skip it and keep trying.
            if (matchedById.isEmpty() && seenBlankIds.isEmpty() && candidate != cleaned) {
                continue
            }

            val missingIds = expectedIds - matchedById.keys
            val error =
                when {
                    missingIds.isEmpty() && matchedById.size == expectedIds.size -> null
                    seenBlankIds.any { it !in matchedById } ->
                        ApiResult.BizError(Exception("Translation payload contained empty translatedText"))
                    else ->
                        ApiResult.BizError(Exception("Translation payload did not cover all source ids"))
                }
            return TranslationDecodeOutcome(
                matched = matchedById.values.toList(),
                missingIds = missingIds,
                error = error,
            )
        }

        val bizError =
            if (sawParsedArray) {
                ApiResult.BizError(Exception("Translation payload did not cover all source ids"))
            } else {
                ApiResult.BizError(Exception("Translation payload was not valid JSON", lastError))
            }
        return TranslationDecodeOutcome(
            matched = emptyList(),
            missingIds = expectedIds,
            error = bizError,
        )
    }

    fun decodeStoredBlocks(rawContent: String?): List<TranslatedArticleBlock> {
        if (rawContent.isNullOrBlank()) return emptyList()
        return try {
            val listType = object : TypeToken<List<TranslatedArticleBlock>>() {}.type
            gson.fromJson<List<TranslatedArticleBlock>>(rawContent, listType).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun collectJsonCandidates(cleaned: String): List<String> {
        val candidates = linkedSetOf<String>()
        fencedCodeBlockRegex.findAll(cleaned).forEach { match ->
            match.groupValues.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let(candidates::add)
        }
        candidates.add(cleaned)
        extractBalancedJsonCandidates(cleaned, '[', ']').forEach(candidates::add)
        extractBalancedJsonCandidates(cleaned, '{', '}').forEach(candidates::add)
        return candidates.toList()
    }

    private fun extractBalancedJsonCandidates(
        text: String,
        openChar: Char,
        closeChar: Char,
    ): List<String> {
        val results = mutableListOf<String>()
        var start = text.indexOf(openChar)
        while (start != -1) {
            var depth = 0
            var inString = false
            var escaped = false
            var foundEnd = -1
            for (index in start until text.length) {
                val ch = text[index]
                if (inString) {
                    when {
                        escaped -> escaped = false
                        ch == '\\' -> escaped = true
                        ch == '"' -> inString = false
                    }
                    continue
                }
                when (ch) {
                    '"' -> inString = true
                    openChar -> depth += 1
                    closeChar -> {
                        depth -= 1
                        if (depth == 0) {
                            foundEnd = index
                            break
                        }
                    }
                }
            }
            if (foundEnd != -1) {
                results += text.substring(start, foundEnd + 1)
                start = text.indexOf(openChar, foundEnd + 1)
            } else {
                start = text.indexOf(openChar, start + 1)
            }
        }
        return results
    }

    private fun extractCandidateObjects(
        root: JsonElement?,
        expectedIds: Set<String>,
    ): List<JsonObject>? {
        if (root == null || root.isJsonNull) return null
        return when {
            root.isJsonArray -> root.asJsonArray.toJsonObjects()
            root.isJsonObject -> {
                val obj = root.asJsonObject
                if (expectedIds.size == 1 && obj.has("id") && !obj.get("id").isJsonNull) {
                    listOf(obj)
                } else {
                    val wrappedArray =
                        wrapperArrayKeys
                            .firstNotNullOfOrNull { key ->
                                obj.get(key)?.takeIf { it.isJsonArray }?.asJsonArray
                            }
                            ?: obj.entrySet()
                                .firstOrNull { (_, value) -> value.isJsonArray }
                                ?.value
                                ?.asJsonArray
                    wrappedArray?.toJsonObjects()
                }
            }
            else -> null
        }
    }

    private fun JsonArray.toJsonObjects(): List<JsonObject> =
        mapNotNull { element -> if (element != null && element.isJsonObject) element.asJsonObject else null }

    private fun JsonObject.readStringField(vararg keys: String): String {
        for (key in keys) {
            val element = get(key) ?: continue
            if (element.isJsonPrimitive && !element.isJsonNull) {
                val value = element.asString.trim()
                if (value.isNotEmpty()) return value
            }
        }
        return ""
    }
}

object TranslationRequestChunker {
    fun chunk(
        sourceBlocks: List<TranslationSourceBlock>,
        maxPayloadChars: Int = 4000,
        maxEstimatedOutputTokens: Int = 450,
    ): List<List<TranslationSourceBlock>> {
        if (sourceBlocks.isEmpty()) return emptyList()

        val chunks = mutableListOf<MutableList<TranslationSourceBlock>>()
        var currentChunk = mutableListOf<TranslationSourceBlock>()

        sourceBlocks.forEach { block ->
            if (currentChunk.isEmpty()) {
                currentChunk.add(block)
                return@forEach
            }

            val candidate = currentChunk + block
            val candidateSize = ArticleTranslationPayloadCodec.encodeSourceBlocks(candidate).length
            val candidateTokens = candidate.sumOf { estimateOutputTokens(it.text) }
            if (candidateSize > maxPayloadChars || candidateTokens > maxEstimatedOutputTokens) {
                chunks += currentChunk
                currentChunk = mutableListOf(block)
            } else {
                currentChunk.add(block)
            }
        }

        if (currentChunk.isNotEmpty()) {
            chunks += currentChunk
        }
        return chunks
    }

    internal fun estimateOutputTokens(text: String): Int {
        val normalizedLength = text.trim().length.coerceAtLeast(1)
        return (normalizedLength / 2.5).toInt().coerceAtLeast(1)
    }
}
