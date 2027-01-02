package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.compose.runtime.compositionLocalOf
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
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
import me.ash.reader.ui.ext.DataStoreKey.Companion.onlineTtsProvider
import me.ash.reader.ui.ext.DataStoreKey.Companion.onlineTtsProviderConfigsJson
import me.ash.reader.ui.ext.dataStore

const val DEFAULT_AZURE_TTS_VOICE = "zh-CN-XiaoxiaoNeural"

enum class OnlineTtsProvider(
    val id: String,
    val defaultEndpoint: String,
    val defaultModel: String,
    val defaultVoice: String,
    val supportsRemoteVoiceFetch: Boolean,
    val supportsInstructions: Boolean,
) {
    AZURE(
        id = "azure",
        defaultEndpoint = "",
        defaultModel = "",
        defaultVoice = DEFAULT_AZURE_TTS_VOICE,
        supportsRemoteVoiceFetch = true,
        supportsInstructions = false,
    ),
    OPENAI_COMPATIBLE(
        id = "openai_compatible",
        defaultEndpoint = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini-tts",
        defaultVoice = "coral",
        supportsRemoteVoiceFetch = false,
        supportsInstructions = true,
    ),
    MINIMAX(
        id = "minimax",
        defaultEndpoint = "https://api.minimaxi.com",
        defaultModel = "speech-2.8-turbo",
        defaultVoice = "Chinese (Mandarin)_News_Anchor",
        supportsRemoteVoiceFetch = false,
        supportsInstructions = false,
    ),
    GEMINI(
        id = "gemini",
        defaultEndpoint = "https://generativelanguage.googleapis.com",
        defaultModel = "gemini-3.8-flash-lite-tts",
        defaultVoice = "Kore",
        supportsRemoteVoiceFetch = true,
        supportsInstructions = true,
    ),
    ELEVENLABS(
        id = "elevenlabs",
        defaultEndpoint = "https://api.elevenlabs.io",
        defaultModel = "eleven_multilingual_v2",
        defaultVoice = "JBFqnCBsd6RMkjVDRZzb",
        supportsRemoteVoiceFetch = true,
        supportsInstructions = false,
    ),
    XIAOMI_MIMO(
        id = "xiaomi_mimo",
        defaultEndpoint = "https://api.xiaomimimo.com/v1",
        defaultModel = "mimo-v2.5-tts",
        defaultVoice = "mimo_default",
        supportsRemoteVoiceFetch = false,
        supportsInstructions = true,
    );

    companion object {
        fun fromId(id: String?): OnlineTtsProvider {
            val normalized = id?.trim().orEmpty()
            return entries.firstOrNull { it.id.equals(normalized, ignoreCase = true) } ?: AZURE
        }
    }
}

data class OnlineTtsProviderProfile(
    val endpoint: String = "",
    val apiKey: String = "",
    val reuseAiPresetId: String = "",
    val model: String = "",
    val voiceName: String = "",
    val instructions: String = "",
)

val LocalAzureTtsConfig = compositionLocalOf { AzureTtsConfig.default }

private val ttsProfileGson = Gson()
private val ttsProfileMapType = object : TypeToken<Map<String, OnlineTtsProviderProfile>>() {}.type

data class AzureTtsConfig(
    val enabled: Boolean = false,
    val endpointOrRegion: String = "",
    val apiKey: String = "",
    val voiceName: String = DEFAULT_AZURE_TTS_VOICE,
    val enableForFullArticle: Boolean = true,
    val enableForSummary: Boolean = true,
    val enableForDailyBrief: Boolean = true,
    val provider: OnlineTtsProvider = OnlineTtsProvider.AZURE,
    val providerConfigsJson: String = "",
) {
    val resolvedRegion: String?
        get() = extractAzureSpeechRegion(endpointOrRegion)

    val selectedVoices: List<String>
        get() = parseAzureVoiceList(voiceName)

    val effectiveVoiceName: String
        get() = selectedVoices.first()

    val isConfigured: Boolean
        get() = isConfiguredFor(emptyList())

    fun profileFor(target: OnlineTtsProvider = provider): OnlineTtsProviderProfile {
        if (target == OnlineTtsProvider.AZURE) {
            return OnlineTtsProviderProfile(
                endpoint = endpointOrRegion,
                apiKey = apiKey,
                model = "",
                voiceName = selectedVoices.joinToString(","),
            )
        }
        val stored = decodeProviderProfiles(providerConfigsJson)[target.id]
        return OnlineTtsProviderProfile(
            endpoint = stored?.endpoint?.trim().orEmpty().ifEmpty { target.defaultEndpoint },
            apiKey = stored?.apiKey?.trim().orEmpty(),
            reuseAiPresetId = stored?.reuseAiPresetId?.trim().orEmpty(),
            model = stored?.model?.trim().orEmpty().ifEmpty { target.defaultModel },
            voiceName =
                parseVoiceList(stored?.voiceName.orEmpty(), target.defaultVoice).joinToString(","),
            instructions = stored?.instructions.orEmpty(),
        )
    }

    fun updateProfile(
        target: OnlineTtsProvider = provider,
        transform: (OnlineTtsProviderProfile) -> OnlineTtsProviderProfile,
    ): AzureTtsConfig {
        val updated = transform(profileFor(target))
        if (target == OnlineTtsProvider.AZURE) {
            return copy(
                endpointOrRegion = updated.endpoint.trim(),
                apiKey = updated.apiKey.trim(),
                voiceName =
                    parseVoiceList(updated.voiceName, DEFAULT_AZURE_TTS_VOICE).joinToString(","),
            )
        }
        val normalized =
            updated.copy(
                endpoint = updated.endpoint.trim(),
                apiKey = updated.apiKey.trim(),
                reuseAiPresetId = updated.reuseAiPresetId.trim(),
                model = updated.model.trim().ifEmpty { target.defaultModel },
                voiceName = parseVoiceList(updated.voiceName, target.defaultVoice).joinToString(","),
                instructions = updated.instructions.trim(),
            )
        val map = decodeProviderProfiles(providerConfigsJson).toMutableMap()
        map[target.id] = normalized
        return copy(providerConfigsJson = ttsProfileGson.toJson(map))
    }

    fun activeSelectedVoices(): List<String> {
        val active = profileFor(provider)
        return parseVoiceList(active.voiceName, provider.defaultVoice)
    }

    fun activeEffectiveVoiceName(): String = activeSelectedVoices().first()

    fun toggleVoiceForActiveProvider(shortName: String): AzureTtsConfig {
        val trimmed = shortName.trim()
        if (trimmed.isEmpty()) return this
        val current = activeSelectedVoices()
        val next =
            if (trimmed in current) {
                if (current.size <= 1) current else current.filterNot { it == trimmed }
            } else {
                current + trimmed
            }
        return updateProfile(provider) { it.copy(voiceName = next.joinToString(",")) }
    }

    fun addVoiceForActiveProvider(shortName: String): AzureTtsConfig {
        val trimmed = shortName.trim()
        if (trimmed.isEmpty()) return this
        val current = activeSelectedVoices()
        return if (trimmed in current) {
            this
        } else {
            updateProfile(provider) { it.copy(voiceName = (current + trimmed).joinToString(",")) }
        }
    }

    fun resolveReusedPreset(aiPresets: List<AiConfigPreset>): AiConfigPreset? {
        if (
            provider != OnlineTtsProvider.OPENAI_COMPATIBLE &&
                provider != OnlineTtsProvider.XIAOMI_MIMO
        ) {
            return null
        }
        val presetId = profileFor(provider).reuseAiPresetId
        if (presetId.isBlank()) return null
        return aiPresets.firstOrNull { it.id == presetId }
    }

    fun resolveEffectiveEndpoint(aiPresets: List<AiConfigPreset> = emptyList()): String {
        if (provider == OnlineTtsProvider.AZURE) return endpointOrRegion.trim()
        val reused = resolveReusedPreset(aiPresets)
        if (reused != null) return reused.baseUrl.trim()
        return profileFor(provider).endpoint.trim().ifEmpty { provider.defaultEndpoint }
    }

    fun resolveEffectiveApiKey(aiPresets: List<AiConfigPreset> = emptyList()): String {
        if (provider == OnlineTtsProvider.AZURE) return apiKey.trim()
        val reused = resolveReusedPreset(aiPresets)
        if (reused != null) return reused.apiKey.trim()
        return profileFor(provider).apiKey.trim()
    }

    fun isConfiguredFor(aiPresets: List<AiConfigPreset> = emptyList()): Boolean =
        when (provider) {
            OnlineTtsProvider.AZURE -> resolvedRegion != null && apiKey.trim().isNotEmpty()
            OnlineTtsProvider.OPENAI_COMPATIBLE ->
                resolveEffectiveEndpoint(aiPresets).isNotBlank() &&
                    profileFor(provider).model.trim().isNotEmpty()
            OnlineTtsProvider.MINIMAX,
            OnlineTtsProvider.GEMINI,
            OnlineTtsProvider.ELEVENLABS,
            OnlineTtsProvider.XIAOMI_MIMO ->
                resolveEffectiveApiKey(aiPresets).isNotBlank() &&
                    profileFor(provider).model.trim().isNotEmpty()
        }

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

    fun appliesTo(contentType: TtsQueueContentType): Boolean = appliesTo(contentType, emptyList())

    fun appliesTo(
        contentType: TtsQueueContentType,
        aiPresets: List<AiConfigPreset>,
    ): Boolean {
        if (!enabled || !isConfiguredFor(aiPresets)) return false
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
                    (DataStoreKey.keys[onlineTtsProvider]?.key as? Preferences.Key<String>)?.let {
                        prefs[it] = snapshot.provider.id
                    }
                    (DataStoreKey.keys[onlineTtsProviderConfigsJson]?.key as? Preferences.Key<String>)?.let {
                        prefs[it] = snapshot.providerConfigsJson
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
            val providerKey = DataStoreKey.keys[onlineTtsProvider]?.key as? Preferences.Key<String>
            val configsKey =
                DataStoreKey.keys[onlineTtsProviderConfigsJson]?.key as? Preferences.Key<String>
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
                provider = OnlineTtsProvider.fromId(providerKey?.let { preferences[it] }),
                providerConfigsJson = configsKey?.let { preferences[it] }.orEmpty(),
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
    parseVoiceList(raw, DEFAULT_AZURE_TTS_VOICE)

internal fun parseVoiceList(raw: String, fallback: String): List<String> =
    raw.split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .ifEmpty { listOf(fallback) }

internal fun decodeProviderProfiles(rawJson: String): Map<String, OnlineTtsProviderProfile> {
    if (rawJson.isBlank()) return emptyMap()
    return runCatching {
        val parsed =
            ttsProfileGson.fromJson<Map<String, OnlineTtsProviderProfile>>(
                rawJson,
                ttsProfileMapType,
            )
        parsed.orEmpty()
    }.getOrDefault(emptyMap())
}
