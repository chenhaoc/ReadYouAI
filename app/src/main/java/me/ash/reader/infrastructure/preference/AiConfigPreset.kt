package me.ash.reader.infrastructure.preference

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.util.UUID
import me.ash.reader.ui.ext.PreferencesKey
import me.ash.reader.ui.ext.dataStore

data class AiConfigPreset(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val provider: String,
)

data class AiConfigPresetState(
    val presets: List<AiConfigPreset>,
    val currentPresetId: String,
)

private val gson = Gson()
private val presetListType = object : TypeToken<List<AiConfigPreset>>() {}.type

fun AiConfigPreset.summary(): String {
    val modelPart = model.ifBlank { "No model" }
    val hostPart = runCatching { java.net.URI(baseUrl).host.orEmpty() }.getOrDefault(baseUrl).ifBlank { baseUrl }
    return listOf(provider, modelPart, hostPart).joinToString(" · ")
}

fun detectAiProvider(baseUrl: String): String {
    val normalized = AiBaseUrlPreference.normalize(baseUrl)
    return when {
        normalized.contains("api.deepseek.com", ignoreCase = true) -> "DeepSeek"
        normalized.contains("api.openai.com", ignoreCase = true) -> "OpenAI"
        else -> "Custom"
    }
}

fun buildAiConfigPreset(
    id: String = UUID.randomUUID().toString(),
    name: String,
    baseUrl: String,
    apiKey: String,
    model: String,
): AiConfigPreset =
    AiConfigPreset(
        id = id,
        name = name.trim().ifBlank { DEFAULT_AI_PRESET_NAME },
        baseUrl = AiBaseUrlPreference.normalize(baseUrl),
        apiKey = apiKey.trim(),
        model = model.trim(),
        provider = detectAiProvider(baseUrl),
    )

fun Preferences.readAiConfigPresetState(): AiConfigPresetState? {
    val presetJson =
        (PreferencesKey.keys[PreferencesKey.aiConfigPresets] as? PreferencesKey.StringKey)
            ?.let { this[it.key] }
            .orEmpty()
    val currentPresetId =
        (PreferencesKey.keys[PreferencesKey.aiCurrentPresetId] as? PreferencesKey.StringKey)
            ?.let { this[it.key] }
            .orEmpty()
    if (presetJson.isBlank()) return null
    val presets = runCatching { gson.fromJson<List<AiConfigPreset>>(presetJson, presetListType) }.getOrDefault(emptyList())
        .map {
            buildAiConfigPreset(
                id = it.id.ifBlank { UUID.randomUUID().toString() },
                name = it.name,
                baseUrl = it.baseUrl,
                apiKey = it.apiKey,
                model = it.model,
            )
        }
        .distinctBy { it.id }
    if (presets.isEmpty()) return null
    val resolvedCurrentPresetId = currentPresetId.takeIf { id -> presets.any { it.id == id } } ?: presets.first().id
    return AiConfigPresetState(presets = presets, currentPresetId = resolvedCurrentPresetId)
}

fun Preferences.readLegacyAiConfigPresetState(): AiConfigPresetState? {
    val legacyBaseUrl = AiBaseUrlPreference.fromPreferences(this).value
    val legacyApiKey = AiApiKeyPreference.fromPreferences(this).value
    val legacyModel = AiModelPreference.fromPreferences(this).value
    if (legacyApiKey.isBlank() && legacyModel.isBlank() && legacyBaseUrl == AiBaseUrlPreference.DEFAULT_BASE_URL) {
        return null
    }
    val preset =
        buildAiConfigPreset(
            name = DEFAULT_AI_PRESET_NAME,
            baseUrl = legacyBaseUrl,
            apiKey = legacyApiKey,
            model = legacyModel,
        )
    return AiConfigPresetState(presets = listOf(preset), currentPresetId = preset.id)
}

suspend fun Context.writeAiConfigPresetState(state: AiConfigPresetState) {
    dataStore.edit { preferences ->
        val presetKey = (PreferencesKey.keys[PreferencesKey.aiConfigPresets] as PreferencesKey.StringKey).key
        val currentKey = (PreferencesKey.keys[PreferencesKey.aiCurrentPresetId] as PreferencesKey.StringKey).key
        val baseUrlKey = (PreferencesKey.keys[PreferencesKey.aiBaseUrl] as PreferencesKey.StringKey).key
        val apiKeyKey = (PreferencesKey.keys[PreferencesKey.aiApiKey] as PreferencesKey.StringKey).key
        val modelKey = (PreferencesKey.keys[PreferencesKey.aiModel] as PreferencesKey.StringKey).key
        preferences[presetKey] = gson.toJson(state.presets)
        preferences[currentKey] = state.currentPresetId
        preferences.remove(baseUrlKey)
        preferences.remove(apiKeyKey)
        preferences.remove(modelKey)
    }
}

const val DEFAULT_FALLBACK_AI_MODEL = "gpt-3.5-turbo"

enum class AiFeatureScene(val key: String) {
    SUMMARY("summary"),
    TRANSLATION("translation"),
    CHAT("chat"),
    COMMUTE_BRIEF("commute_brief"),
    DAILY_BRIEF("daily_brief");

    companion object {
        fun fromKey(key: String): AiFeatureScene? = entries.firstOrNull { it.key == key }
    }
}

data class ResolvedAiConfig(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val presetId: String? = null,
    val presetName: String? = null,
    val isSceneOverride: Boolean = false,
) {
    val isConfigured: Boolean
        get() = baseUrl.isNotBlank() && apiKey.isNotBlank()

    val effectiveModel: String
        get() = model.ifBlank { DEFAULT_FALLBACK_AI_MODEL }
}

private val stringMapType = object : TypeToken<Map<String, String>>() {}.type

fun parseAiScenePresetBindings(
    rawJson: String,
    validPresetIds: Set<String>,
): Map<AiFeatureScene, String> {
    if (rawJson.isBlank() || validPresetIds.isEmpty()) return emptyMap()
    val rawMap =
        runCatching { gson.fromJson<Map<String, String>>(rawJson, stringMapType) }
            .getOrNull()
            ?: return emptyMap()
    val result = linkedMapOf<AiFeatureScene, String>()
    rawMap.forEach { (key, value) ->
        val scene = AiFeatureScene.fromKey(key) ?: return@forEach
        val presetId = value.trim()
        if (presetId.isNotEmpty() && presetId in validPresetIds) {
            result[scene] = presetId
        }
    }
    return result
}

fun serializeAiScenePresetBindings(bindings: Map<AiFeatureScene, String>): String {
    val normalized = linkedMapOf<String, String>()
    bindings.forEach { (scene, presetId) ->
        val trimmed = presetId.trim()
        if (trimmed.isNotEmpty()) {
            normalized[scene.key] = trimmed
        }
    }
    if (normalized.isEmpty()) return ""
    return gson.toJson(normalized)
}

fun Preferences.readAiScenePresetBindings(
    validPresetIds: Set<String>,
): Map<AiFeatureScene, String> {
    val raw =
        (PreferencesKey.keys[PreferencesKey.aiScenePresetBindings] as? PreferencesKey.StringKey)
            ?.let { this[it.key] }
            .orEmpty()
    return parseAiScenePresetBindings(rawJson = raw, validPresetIds = validPresetIds)
}

suspend fun Context.setAiScenePresetBinding(
    scene: AiFeatureScene,
    presetId: String?,
) {
    dataStore.edit { preferences ->
        val bindingsKey =
            (PreferencesKey.keys[PreferencesKey.aiScenePresetBindings] as PreferencesKey.StringKey).key
        val validPresetIds =
            (preferences.readAiConfigPresetState() ?: preferences.readLegacyAiConfigPresetState())
                ?.presets
                .orEmpty()
                .mapTo(hashSetOf()) { it.id }
        val updated =
            preferences.readAiScenePresetBindings(validPresetIds).toMutableMap().apply {
                val trimmed = presetId?.trim().orEmpty()
                if (trimmed.isEmpty() || trimmed !in validPresetIds) {
                    remove(scene)
                } else {
                    this[scene] = trimmed
                }
            }
        val serialized = serializeAiScenePresetBindings(updated)
        if (serialized.isEmpty()) {
            preferences.remove(bindingsKey)
        } else {
            preferences[bindingsKey] = serialized
        }
    }
}

fun Settings.resolveAiConfig(scene: AiFeatureScene): ResolvedAiConfig {
    val boundPresetId = aiScenePresetBindings[scene]
    if (!boundPresetId.isNullOrBlank()) {
        aiConfigPresets.firstOrNull { it.id == boundPresetId }?.let { preset ->
            return ResolvedAiConfig(
                baseUrl = preset.baseUrl,
                apiKey = preset.apiKey,
                model = preset.model,
                presetId = preset.id,
                presetName = preset.name,
                isSceneOverride = true,
            )
        }
    }
    aiConfigPresets.firstOrNull { it.id == aiCurrentPresetId }?.let { preset ->
        return ResolvedAiConfig(
            baseUrl = preset.baseUrl,
            apiKey = preset.apiKey,
            model = preset.model,
            presetId = preset.id,
            presetName = preset.name,
            isSceneOverride = false,
        )
    }
    return ResolvedAiConfig(
        baseUrl = aiBaseUrl.value,
        apiKey = aiApiKey.value,
        model = aiModel.value,
        presetId = null,
        presetName = null,
        isSceneOverride = false,
    )
}

fun Settings.isAiConfiguredFor(scene: AiFeatureScene): Boolean = resolveAiConfig(scene).isConfigured

fun Settings.collectConfiguredAiSecrets(scene: AiFeatureScene): List<String> =
    listOf(resolveAiConfig(scene).apiKey, aiApiKey.value)
        .filter { it.isNotBlank() }
        .distinct()

suspend fun Context.updateAiConfigPresetState(
    fallback: AiConfigPresetState? = null,
    transform: (AiConfigPresetState) -> AiConfigPresetState,
) {
    dataStore.edit { preferences ->
        val presetKey = (PreferencesKey.keys[PreferencesKey.aiConfigPresets] as PreferencesKey.StringKey).key
        val currentKey = (PreferencesKey.keys[PreferencesKey.aiCurrentPresetId] as PreferencesKey.StringKey).key
        val bindingsKey =
            (PreferencesKey.keys[PreferencesKey.aiScenePresetBindings] as PreferencesKey.StringKey).key
        val currentState = preferences.readAiConfigPresetState() ?: fallback ?: AiConfigPresetState(emptyList(), "")
        val nextState = transform(currentState)
        if (nextState.presets.isEmpty()) {
            val baseUrlKey = (PreferencesKey.keys[PreferencesKey.aiBaseUrl] as PreferencesKey.StringKey).key
            val apiKeyKey = (PreferencesKey.keys[PreferencesKey.aiApiKey] as PreferencesKey.StringKey).key
            val modelKey = (PreferencesKey.keys[PreferencesKey.aiModel] as PreferencesKey.StringKey).key
            preferences.remove(presetKey)
            preferences.remove(currentKey)
            preferences.remove(bindingsKey)
            preferences.remove(baseUrlKey)
            preferences.remove(apiKeyKey)
            preferences.remove(modelKey)
        } else {
            val resolvedCurrentId =
                nextState.currentPresetId.takeIf { id -> nextState.presets.any { it.id == id } }
                    ?: nextState.presets.first().id
            preferences[presetKey] = gson.toJson(nextState.presets)
            preferences[currentKey] = resolvedCurrentId

            val validPresetIds = nextState.presets.mapTo(hashSetOf()) { it.id }
            val prunedBindings = preferences.readAiScenePresetBindings(validPresetIds)
            val serializedBindings = serializeAiScenePresetBindings(prunedBindings)
            if (serializedBindings.isEmpty()) {
                preferences.remove(bindingsKey)
            } else {
                preferences[bindingsKey] = serializedBindings
            }
        }
    }
}

const val DEFAULT_AI_PRESET_NAME = "Default"

fun resolvePresetIdAfterDelete(
    remaining: List<AiConfigPreset>,
    previousCurrentPresetId: String,
): String =
    previousCurrentPresetId.takeIf { id -> remaining.any { it.id == id } }
        ?: remaining.firstOrNull()?.id.orEmpty()
