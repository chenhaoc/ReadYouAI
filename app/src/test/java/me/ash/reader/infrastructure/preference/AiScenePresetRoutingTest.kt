package me.ash.reader.infrastructure.preference

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiScenePresetRoutingTest {

    private val fastPreset =
        AiConfigPreset(
            id = "preset-fast",
            name = "Fast",
            baseUrl = "https://api.fast.example/v1",
            apiKey = "sk-fast",
            model = "gpt-4o-mini",
            provider = "Custom",
        )

    private val strongPreset =
        AiConfigPreset(
            id = "preset-strong",
            name = "Strong",
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-strong",
            model = "gpt-4.1",
            provider = "OpenAI",
        )

    private val blankModelPreset =
        AiConfigPreset(
            id = "preset-blank-model",
            name = "BlankModel",
            baseUrl = "https://api.blank.example/v1",
            apiKey = "sk-blank",
            model = "",
            provider = "Custom",
        )

    @Test
    fun parseAndSerializeBindings_roundTripAndFilterInvalidEntries() {
        val serialized =
            serializeAiScenePresetBindings(
                mapOf(
                    AiFeatureScene.SUMMARY to "preset-fast",
                    AiFeatureScene.CHAT to "preset-strong",
                    AiFeatureScene.TRANSLATION to "   ",
                )
            )
        val parsed =
            parseAiScenePresetBindings(
                rawJson = serialized,
                validPresetIds = setOf("preset-fast", "preset-strong"),
            )
        assertEquals(
            mapOf(
                AiFeatureScene.SUMMARY to "preset-fast",
                AiFeatureScene.CHAT to "preset-strong",
            ),
            parsed,
        )

        val pruned =
            parseAiScenePresetBindings(
                rawJson = """{"summary":"preset-fast","chat":"deleted","unknown_scene":"preset-fast"}""",
                validPresetIds = setOf("preset-fast"),
            )
        assertEquals(mapOf(AiFeatureScene.SUMMARY to "preset-fast"), pruned)

        assertEquals(
            emptyMap<AiFeatureScene, String>(),
            parseAiScenePresetBindings("{not-json", setOf("preset-fast")),
        )
        assertEquals("", serializeAiScenePresetBindings(emptyMap()))
    }

    @Test
    fun resolveAiConfig_prefersSceneOverrideThenDefaultPresetThenLegacyFields() {
        val settings =
            Settings(
                aiConfigPresets = listOf(fastPreset, strongPreset, blankModelPreset),
                aiCurrentPresetId = fastPreset.id,
                aiScenePresetBindings =
                    mapOf(
                        AiFeatureScene.CHAT to strongPreset.id,
                        AiFeatureScene.TRANSLATION to blankModelPreset.id,
                        AiFeatureScene.COMMUTE_BRIEF to "missing-preset",
                    ),
                aiBaseUrl = AiBaseUrlPreference("https://legacy.example/v1"),
                aiApiKey = AiApiKeyPreference("sk-legacy"),
                aiModel = AiModelPreference("legacy-model"),
            )

        val chatConfig = settings.resolveAiConfig(AiFeatureScene.CHAT)
        assertEquals(strongPreset.baseUrl, chatConfig.baseUrl)
        assertEquals(strongPreset.apiKey, chatConfig.apiKey)
        assertEquals("gpt-4.1", chatConfig.effectiveModel)
        assertEquals(strongPreset.id, chatConfig.presetId)
        assertEquals(strongPreset.name, chatConfig.presetName)
        assertTrue(chatConfig.isSceneOverride)

        val summaryConfig = settings.resolveAiConfig(AiFeatureScene.SUMMARY)
        assertEquals(fastPreset.id, summaryConfig.presetId)
        assertEquals("gpt-4o-mini", summaryConfig.effectiveModel)
        assertFalse(summaryConfig.isSceneOverride)

        val translationConfig = settings.resolveAiConfig(AiFeatureScene.TRANSLATION)
        assertEquals(DEFAULT_FALLBACK_AI_MODEL, translationConfig.effectiveModel)
        assertTrue(translationConfig.isSceneOverride)

        val commuteConfig = settings.resolveAiConfig(AiFeatureScene.COMMUTE_BRIEF)
        assertEquals(fastPreset.id, commuteConfig.presetId)
        assertFalse(commuteConfig.isSceneOverride)

        val legacySettings =
            Settings(
                aiBaseUrl = AiBaseUrlPreference("https://legacy.example/v1"),
                aiApiKey = AiApiKeyPreference("sk-legacy"),
                aiModel = AiModelPreference(""),
            )
        val legacyResolved = legacySettings.resolveAiConfig(AiFeatureScene.SUMMARY)
        assertEquals("https://legacy.example/v1", legacyResolved.baseUrl)
        assertEquals("sk-legacy", legacyResolved.apiKey)
        assertEquals(DEFAULT_FALLBACK_AI_MODEL, legacyResolved.effectiveModel)
        assertNull(legacyResolved.presetId)
        assertFalse(legacyResolved.isSceneOverride)
    }

    @Test
    fun isAiConfiguredFor_andCollectConfiguredAiSecrets_respectSceneOverride() {
        val unconfiguredDefault = fastPreset.copy(apiKey = "")
        val settings =
            Settings(
                aiConfigPresets = listOf(unconfiguredDefault, strongPreset),
                aiCurrentPresetId = unconfiguredDefault.id,
                aiScenePresetBindings = mapOf(AiFeatureScene.CHAT to strongPreset.id),
                aiApiKey = AiApiKeyPreference("sk-default-legacy"),
            )

        assertFalse(settings.isAiConfiguredFor(AiFeatureScene.SUMMARY))
        assertTrue(settings.isAiConfiguredFor(AiFeatureScene.CHAT))
        assertEquals(
            listOf("sk-strong", "sk-default-legacy"),
            settings.collectConfiguredAiSecrets(AiFeatureScene.CHAT),
        )
    }

    @Test
    fun resolvePresetIdAfterDelete_keepsCurrentWhenStillPresentElseFallsBack() {
        assertEquals(
            strongPreset.id,
            resolvePresetIdAfterDelete(
                remaining = listOf(fastPreset, strongPreset),
                previousCurrentPresetId = strongPreset.id,
            ),
        )
        assertEquals(
            fastPreset.id,
            resolvePresetIdAfterDelete(
                remaining = listOf(fastPreset, blankModelPreset),
                previousCurrentPresetId = strongPreset.id,
            ),
        )
        assertEquals(
            "",
            resolvePresetIdAfterDelete(
                remaining = emptyList(),
                previousCurrentPresetId = strongPreset.id,
            ),
        )
    }
}
