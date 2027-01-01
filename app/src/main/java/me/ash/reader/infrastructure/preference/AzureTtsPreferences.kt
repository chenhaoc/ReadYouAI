package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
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
import me.ash.reader.ui.ext.put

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

    val effectiveVoiceName: String
        get() = voiceName.trim().ifBlank { DEFAULT_AZURE_TTS_VOICE }

    val isConfigured: Boolean
        get() = resolvedRegion != null && apiKey.trim().isNotEmpty()

    fun appliesTo(contentType: TtsQueueContentType): Boolean {
        if (!enabled || !isConfigured) return false
        return when (contentType) {
            TtsQueueContentType.FullArticle -> enableForFullArticle
            TtsQueueContentType.AiSummary -> enableForSummary
            TtsQueueContentType.DailyBrief -> enableForDailyBrief
            TtsQueueContentType.EmbeddedAudio -> false
        }
    }

    fun save(context: Context, scope: CoroutineScope) {
        scope.launch {
            context.dataStore.put(azureTtsEnabled, enabled)
            context.dataStore.put(azureTtsEndpoint, endpointOrRegion.trim())
            context.dataStore.put(azureTtsApiKey, apiKey.trim())
            context.dataStore.put(azureTtsVoice, effectiveVoiceName)
            context.dataStore.put(azureTtsScopeFullArticle, enableForFullArticle)
            context.dataStore.put(azureTtsScopeSummary, enableForSummary)
            context.dataStore.put(azureTtsScopeDailyBrief, enableForDailyBrief)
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
