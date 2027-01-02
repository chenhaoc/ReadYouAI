package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.ui.ext.DataStoreKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.azureTtsApiKey
import me.ash.reader.ui.ext.DataStoreKey.Companion.azureTtsEnabled
import me.ash.reader.ui.ext.DataStoreKey.Companion.azureTtsEndpoint
import me.ash.reader.ui.ext.DataStoreKey.Companion.azureTtsScopeDailyBrief
import me.ash.reader.ui.ext.DataStoreKey.Companion.azureTtsScopeFullArticle
import me.ash.reader.ui.ext.DataStoreKey.Companion.azureTtsScopeSummary
import me.ash.reader.ui.ext.DataStoreKey.Companion.azureTtsVoice
import me.ash.reader.ui.ext.dataStore

const val DEFAULT_AZURE_TTS_VOICE = "zh-CN-XiaoxiaoNeural"

val LocalAzureTtsConfig = compositionLocalOf { AzureTtsConfig.default }

data class AzureTtsConfig(
    val enabled: Boolean = false,
    val endpointOrRegion: String = "",
    val apiKey: String = "",
    val voiceName: String = DEFAULT_AZURE_TTS_VOICE,
    val enableForFullArticle: Boolean = true,
    val enableForSummary: Boolean = true,
    val enableForDailyBrief: Boolean = true,
) {
    val resolvedRegion: String?
        get() = extractAzureSpeechRegion(endpointOrRegion)

    val selectedVoices: List<String>
        get() = parseAzureVoiceList(voiceName)

    val effectiveVoiceName: String
        get() = selectedVoices.first()

    val isConfigured: Boolean
        get() = resolvedRegion != null && apiKey.trim().isNotEmpty()

    fun withSelectedVoices(voices: List<String>): AzureTtsConfig {
        val normalized =
            voices.map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty {
                listOf(DEFAULT_AZURE_TTS_VOICE)
            }
        return copy(voiceName = normalized.joinToString(","))
    }

    fun toggleVoice(shortName: String): AzureTtsConfig {
        val trimmed = shortName.trim()
        if (trimmed.isEmpty()) return this
        val current = selectedVoices
        val next =
            if (trimmed in current) {
                if (current.size <= 1) current else current.filterNot { it == trimmed }
            } else {
                current + trimmed
            }
        return withSelectedVoices(next)
    }

    fun addVoice(shortName: String): AzureTtsConfig {
        val trimmed = shortName.trim()
        if (trimmed.isEmpty()) return this
        val current = selectedVoices
        return if (trimmed in current) this else withSelectedVoices(current + trimmed)
    }

    fun appliesTo(contentType: TtsQueueContentType): Boolean {
        if (!enabled || !isConfigured) return false
        return when (contentType) {
            TtsQueueContentType.FullArticle -> enableForFullArticle
            TtsQueueContentType.AiSummary -> enableForSummary
            TtsQueueContentType.DailyBrief -> enableForDailyBrief
            TtsQueueContentType.EmbeddedAudio -> false
        }
    }

    @Suppress("UNCHECKED_CAST")
    fun save(context: Context, scope: CoroutineScope) {
        val snapshot = this
        scope.launch {
            withContext(NonCancellable) {
                context.dataStore.edit { prefs ->
                    (DataStoreKey.keys[azureTtsEnabled]?.key as? Preferences.Key<Boolean>)?.let {
                        prefs[it] = snapshot.enabled
                    }
                    (DataStoreKey.keys[azureTtsEndpoint]?.key as? Preferences.Key<String>)?.let {
                        prefs[it] = snapshot.endpointOrRegion.trim()
                    }
                    (DataStoreKey.keys[azureTtsApiKey]?.key as? Preferences.Key<String>)?.let {
                        prefs[it] = snapshot.apiKey.trim()
                    }
                    (DataStoreKey.keys[azureTtsVoice]?.key as? Preferences.Key<String>)?.let {
                        prefs[it] = snapshot.selectedVoices.joinToString(",")
                    }
                    (DataStoreKey.keys[azureTtsScopeFullArticle]?.key as? Preferences.Key<Boolean>)?.let {
                        prefs[it] = snapshot.enableForFullArticle
                    }
                    (DataStoreKey.keys[azureTtsScopeSummary]?.key as? Preferences.Key<Boolean>)?.let {
                        prefs[it] = snapshot.enableForSummary
                    }
                    (DataStoreKey.keys[azureTtsScopeDailyBrief]?.key as? Preferences.Key<Boolean>)?.let {
                        prefs[it] = snapshot.enableForDailyBrief
                    }
                }
            }
        }
    }

    companion object {
        val default = AzureTtsConfig()

        @Suppress("UNCHECKED_CAST")
        fun fromPreferences(preferences: Preferences): AzureTtsConfig {
            val enabledKey = DataStoreKey.keys[azureTtsEnabled]?.key as? Preferences.Key<Boolean>
            val endpointKey = DataStoreKey.keys[azureTtsEndpoint]?.key as? Preferences.Key<String>
            val apiKeyKey = DataStoreKey.keys[azureTtsApiKey]?.key as? Preferences.Key<String>
            val voiceKey = DataStoreKey.keys[azureTtsVoice]?.key as? Preferences.Key<String>
            val fullKey = DataStoreKey.keys[azureTtsScopeFullArticle]?.key as? Preferences.Key<Boolean>
            val summaryKey = DataStoreKey.keys[azureTtsScopeSummary]?.key as? Preferences.Key<Boolean>
            val briefKey = DataStoreKey.keys[azureTtsScopeDailyBrief]?.key as? Preferences.Key<Boolean>
            return AzureTtsConfig(
                enabled = enabledKey?.let { preferences[it] } ?: default.enabled,
                endpointOrRegion = endpointKey?.let { preferences[it] } ?: default.endpointOrRegion,
                apiKey = apiKeyKey?.let { preferences[it] } ?: default.apiKey,
                voiceName =
                    voiceKey?.let { preferences[it] }?.takeIf { it.isNotBlank() }
                        ?: default.voiceName,
                enableForFullArticle = fullKey?.let { preferences[it] } ?: default.enableForFullArticle,
                enableForSummary = summaryKey?.let { preferences[it] } ?: default.enableForSummary,
                enableForDailyBrief = briefKey?.let { preferences[it] } ?: default.enableForDailyBrief,
            )
        }
    }
}

private val azureRegionHostRegex =
    Regex("""(?:https?://)?([a-z0-9-]+)\.(?:api\.cognitive|tts\.speech)\.microsoft\.com""", RegexOption.IGNORE_CASE)
private val plainAzureRegionRegex = Regex("""^[a-z]{2,}[a-z0-9-]{1,30}$""", RegexOption.IGNORE_CASE)

fun extractAzureSpeechRegion(endpointOrRegion: String): String? {
    val trimmed = endpointOrRegion.trim()
    if (trimmed.isEmpty()) return null
    azureRegionHostRegex.find(trimmed)?.let { match ->
        return match.groupValues[1].lowercase()
    }
    if (plainAzureRegionRegex.matches(trimmed)) {
        return trimmed.lowercase()
    }
    return null
}

fun parseAzureVoiceList(raw: String): List<String> =
    raw.split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .ifEmpty { listOf(DEFAULT_AZURE_TTS_VOICE) }
