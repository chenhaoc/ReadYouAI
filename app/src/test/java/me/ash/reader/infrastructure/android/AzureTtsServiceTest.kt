package me.ash.reader.infrastructure.android

import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.infrastructure.preference.AzureTtsConfig
import me.ash.reader.infrastructure.preference.extractAzureSpeechRegion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AzureTtsServiceTest {

    @Test
    fun extractAzureSpeechRegion_parsesRegionAndFullEndpointUrls() {
        assertEquals("eastasia", extractAzureSpeechRegion("eastasia"))
        assertEquals("eastasia", extractAzureSpeechRegion("  EastAsia  "))
        assertEquals(
            "eastasia",
            extractAzureSpeechRegion("https://eastasia.api.cognitive.microsoft.com/"),
        )
        assertEquals(
            "japaneast",
            extractAzureSpeechRegion("https://japaneast.tts.speech.microsoft.com/cognitiveservices/v1"),
        )
        assertNull(extractAzureSpeechRegion(""))
        assertNull(extractAzureSpeechRegion("https://example.com/api"))
    }

    @Test
    fun azureTtsConfig_respectsPerContentTypeScopes() {
        val config =
            AzureTtsConfig(
                enabled = true,
                endpointOrRegion = "https://eastasia.api.cognitive.microsoft.com/",
                apiKey = "test-key",
                voiceName = "zh-CN-XiaoxiaoNeural",
                enableForFullArticle = false,
                enableForSummary = true,
                enableForDailyBrief = true,
            )

        assertTrue(config.isConfigured)
        assertFalse(config.appliesTo(TtsQueueContentType.FullArticle))
        assertTrue(config.appliesTo(TtsQueueContentType.AiSummary))
        assertTrue(config.appliesTo(TtsQueueContentType.DailyBrief))
        assertFalse(config.appliesTo(TtsQueueContentType.EmbeddedAudio))
        assertFalse(config.copy(enabled = false).appliesTo(TtsQueueContentType.DailyBrief))
    }

    @Test
    fun buildAzureSsml_escapesXmlSpecialCharactersAndDerivesLocale() {
        val ssml = buildAzureSsml("zh-CN-YunxiNeural", "A & B < C > \"D\" 'E'")
        assertTrue(ssml.contains("xml:lang='zh-CN'"))
        assertTrue(ssml.contains("name='zh-CN-YunxiNeural'"))
        assertTrue(ssml.contains("A &amp; B &lt; C &gt; &quot;D&quot; &apos;E&apos;"))

        // 3-letter Azure locales (Cantonese/Wu/Filipino) are preserved
        assertEquals("yue-CN", extractLocaleFromVoiceName("yue-CN-XiaoMinNeural"))
        assertEquals("fil-PH", extractLocaleFromVoiceName("fil-PH-BlessicaNeural"))
        // Malicious locale characters fall back safely to zh-CN
        assertEquals("zh-CN", extractLocaleFromVoiceName("a'-b'-Injected"))

        // Unpaired surrogates and illegal XML 1.0 chars are stripped while valid emoji pair stays
        val unpairedHigh = '\uD83D'
        val validEmoji = "\uD83D\uDE00"
        val escaped = escapeXmlForSsml("hi${unpairedHigh}ok${validEmoji}\uFFFE\u007F")
        assertEquals("hiok$validEmoji", escaped)
    }

    @Test
    fun parseAzureVoicesJson_parsesAndPrioritizesFeaturedChineseVoices() {
        val json =
            """
            [
              {"ShortName":"en-US-JennyNeural","LocalName":"Jenny","DisplayName":"Jenny","Locale":"en-US","Gender":"Female"},
              {"ShortName":"zh-CN-YunxiNeural","LocalName":"云希","DisplayName":"Yunxi","Locale":"zh-CN","Gender":"Male","StyleList":["narration-relaxed"]},
              {"ShortName":"zh-CN-XiaoxiaoNeural","LocalName":"晓晓","DisplayName":"Xiaoxiao","Locale":"zh-CN","Gender":"Female","StyleList":["chat","newscast"]}
            ]
            """.trimIndent()

        val voices = parseAzureVoicesJson(json)
        assertEquals(3, voices.size)
        assertEquals("zh-CN-XiaoxiaoNeural", voices[0].shortName)
        assertEquals("zh-CN-YunxiNeural", voices[1].shortName)
        assertEquals("en-US-JennyNeural", voices[2].shortName)
        assertEquals(2, voices[0].styleCount)
    }

    @Test
    fun multiVoiceConfig_togglesAndPreservesAtLeastOneVoice() {
        var config = AzureTtsConfig(voiceName = "zh-CN-XiaoxiaoNeural")
        assertEquals(listOf("zh-CN-XiaoxiaoNeural"), config.selectedVoices)

        // Cannot remove the last remaining voice
        config = config.toggleVoice("zh-CN-XiaoxiaoNeural")
        assertEquals(listOf("zh-CN-XiaoxiaoNeural"), config.selectedVoices)

        // Add second and third voices
        config = config.toggleVoice("zh-CN-YunxiNeural").toggleVoice("zh-CN-YunyangNeural")
        assertEquals(
            listOf("zh-CN-XiaoxiaoNeural", "zh-CN-YunxiNeural", "zh-CN-YunyangNeural"),
            config.selectedVoices,
        )

        // Remove first voice now allowed
        config = config.toggleVoice("zh-CN-XiaoxiaoNeural")
        assertEquals(listOf("zh-CN-YunxiNeural", "zh-CN-YunyangNeural"), config.selectedVoices)
    }

    @Test
    fun pickVoiceFromPool_supportsSingleAndMultipleVoices() {
        assertEquals("zh-CN-XiaoxiaoNeural", pickVoiceFromPool(listOf("zh-CN-XiaoxiaoNeural")))
        val pool = listOf("zh-CN-XiaoxiaoNeural", "zh-CN-YunxiNeural", "zh-CN-YunyangNeural")
        val picked = pickVoiceFromPool(pool, kotlin.random.Random(42))
        assertTrue(picked in pool)
    }
}
