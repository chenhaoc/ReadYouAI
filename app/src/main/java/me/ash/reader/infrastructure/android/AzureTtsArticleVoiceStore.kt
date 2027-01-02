package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.random.Random
import me.ash.reader.infrastructure.preference.DEFAULT_AZURE_TTS_VOICE

@Singleton
class AzureTtsArticleVoiceStore
@Inject
constructor(
    @ApplicationContext private val context: Context,
) {
    private val gson = Gson()
    private val lock = Any()
    private val file: File
        get() = File(context.filesDir, FILE_NAME)

    fun resolveVoiceForArticle(
        articleId: String,
        candidateVoices: List<String>,
        random: Random = Random.Default,
    ): String =
        synchronized(lock) {
            val normalizedId = articleId.trim()
            val normalizedCandidates =
                candidateVoices.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty {
                    listOf(DEFAULT_AZURE_TTS_VOICE)
                }
            if (normalizedId.isEmpty()) {
                return@synchronized pickVoiceFromPool(normalizedCandidates, random)
            }

            val existing = loadMapInternal()
            val pinned = existing[normalizedId]?.trim()?.takeIf { it.isNotEmpty() }
            if (pinned != null) {
                return@synchronized pinned
            }

            val chosen = pickVoiceFromPool(normalizedCandidates, random)
            val updated = LinkedHashMap<String, String>(existing.size + 1)
            updated.putAll(existing)
            updated[normalizedId] = chosen
            while (updated.size > MAX_PINNED_ARTICLES) {
                val oldestKey = updated.keys.firstOrNull() ?: break
                updated.remove(oldestKey)
            }
            saveMapInternal(updated)
            chosen
        }

    internal fun getPinnedVoice(articleId: String): String? =
        synchronized(lock) { loadMapInternal()[articleId.trim()] }

    private fun loadMapInternal(): LinkedHashMap<String, String> =
        runCatching {
            val target = file
            if (!target.isFile) return@runCatching LinkedHashMap()
            val type = object : TypeToken<LinkedHashMap<String, String>>() {}.type
            gson.fromJson<LinkedHashMap<String, String>>(target.readText(), type) ?: LinkedHashMap()
        }.getOrDefault(LinkedHashMap())

    private fun saveMapInternal(map: LinkedHashMap<String, String>) {
        runCatching {
            val target = file
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "$FILE_NAME.tmp")
            val json = gson.toJson(map)
            tmp.writeText(json)
            if (!tmp.renameTo(target)) {
                target.writeText(json)
                tmp.delete()
            }
        }
    }

    companion object {
        private const val FILE_NAME = "azure_tts_article_voices.json"
        private const val MAX_PINNED_ARTICLES = 2_000
    }
}

internal fun pickVoiceFromPool(
    candidates: List<String>,
    random: Random = Random.Default,
): String {
    val clean = candidates.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (clean.isEmpty()) return DEFAULT_AZURE_TTS_VOICE
    if (clean.size == 1) return clean.first()
    return clean[random.nextInt(clean.size)]
}
