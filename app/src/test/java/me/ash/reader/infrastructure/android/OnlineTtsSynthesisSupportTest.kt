package me.ash.reader.infrastructure.android

import com.google.gson.JsonParser
import java.util.Base64
import me.ash.reader.infrastructure.android.ttsqueue.TtsQueueContentType
import me.ash.reader.infrastructure.preference.AiConfigPreset
import me.ash.reader.infrastructure.preference.AzureTtsConfig
import me.ash.reader.infrastructure.preference.OnlineTtsProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OnlineTtsSynthesisSupportTest {

    private val samplePreset =
        AiConfigPreset(
            id = "preset-sf",
            name = "SiliconFlow",
            baseUrl = "https://api.siliconflow.cn/v1",
            apiKey = "sk-sf-1234",
            model = "deepseek-ai/DeepSeek-V3",
            provider = "Custom",
        )

    @Test
    fun providerConfigs_persistIndependentlyWithoutClobberingOtherProviders() {
        var config =
            AzureTtsConfig(
                enabled = true,
                endpointOrRegion = "eastasia",
                apiKey = "az-key",
                voiceName = "zh-CN-XiaoxiaoNeural",
            )

        config =
            config.copy(provider = OnlineTtsProvider.OPENAI_COMPATIBLE).updateProfile {
                it.copy(
                    reuseAiPresetId = "preset-sf",
                    model = "FunAudioLLM/CosyVoice2-0.5B",
                    voiceName = "FunAudioLLM/CosyVoice2-0.5B:alex",
                    instructions = "语速平稳",
                )
            }
        config =
            config.copy(provider = OnlineTtsProvider.MINIMAX).updateProfile {
                it.copy(
                    endpoint = "https://api.minimax.io",
                    apiKey = "mm-key",
                    model = "speech-2.8-hd",
                    voiceName = "Chinese (Mandarin)_Gentleman",
                )
            }

        // Switching back preserves each provider's fields cleanly
        val azure = config.copy(provider = OnlineTtsProvider.AZURE)
        assertEquals("eastasia", azure.endpointOrRegion)
        assertEquals("az-key", azure.apiKey)
        assertTrue(azure.isConfiguredFor(listOf(samplePreset)))

        val openai = config.copy(provider = OnlineTtsProvider.OPENAI_COMPATIBLE)
        assertEquals("https://api.siliconflow.cn/v1", openai.resolveEffectiveEndpoint(listOf(samplePreset)))
        assertEquals("sk-sf-1234", openai.resolveEffectiveApiKey(listOf(samplePreset)))
        assertEquals("FunAudioLLM/CosyVoice2-0.5B", openai.profileFor().model)
        assertEquals(listOf("FunAudioLLM/CosyVoice2-0.5B:alex"), openai.activeSelectedVoices())
        assertTrue(openai.isConfiguredFor(listOf(samplePreset)))
        assertTrue(openai.appliesTo(TtsQueueContentType.DailyBrief, listOf(samplePreset)))

        // Self-hosted OpenAI-compatible server allows empty API key
        val selfHosted =
            AzureTtsConfig(enabled = true, provider = OnlineTtsProvider.OPENAI_COMPATIBLE)
                .updateProfile {
                    it.copy(endpoint = "http://192.168.31.10:8880/v1", apiKey = "", model = "kokoro")
                }
        assertTrue(selfHosted.isConfiguredFor(emptyList()))

        val minimax = config.copy(provider = OnlineTtsProvider.MINIMAX)
        assertEquals("https://api.minimax.io", minimax.resolveEffectiveEndpoint())
        assertEquals("mm-key", minimax.resolveEffectiveApiKey())
        assertEquals("speech-2.8-hd", minimax.profileFor().model)
        assertTrue(minimax.isConfiguredFor())
        assertFalse(minimax.updateProfile { it.copy(apiKey = "") }.isConfiguredFor())
    }

    @Test
    fun openAiSpeech_urlPayloadAndModelSorting() {
        assertEquals("https://api.openai.com/v1/audio/speech", resolveOpenAiSpeechUrl("https://api.openai.com/v1"))
        assertEquals("https://api.openai.com/v1/audio/speech", resolveOpenAiSpeechUrl("https://api.openai.com/v1/"))
        assertEquals(
            "https://my.proxy/v1/audio/speech",
            resolveOpenAiSpeechUrl("https://my.proxy/v1/audio/speech"),
        )

        val withoutStyle =
            JsonParser.parseString(buildOpenAiSpeechPayload("tts-1", "coral", "你好", "")).asJsonObject
        assertEquals("tts-1", withoutStyle.get("model").asString)
        assertEquals("coral", withoutStyle.get("voice").asString)
        assertEquals("mp3", withoutStyle.get("response_format").asString)
        assertNull(withoutStyle.get("instructions"))

        val withStyle =
            JsonParser.parseString(buildOpenAiSpeechPayload("gpt-4o-mini-tts", "nova", "你好", "沉稳新闻腔"))
                .asJsonObject
        assertEquals("沉稳新闻腔", withStyle.get("instructions").asString)

        val sorted =
            sortTtsCandidateModels(
                listOf("gpt-4o", "deepseek-chat", "tts-1", "FunAudioLLM/CosyVoice2-0.5B", "IndexTeam/IndexTTS-2")
            )
        assertEquals(
            listOf("FunAudioLLM/CosyVoice2-0.5B", "IndexTeam/IndexTTS-2", "tts-1"),
            sorted.take(3),
        )
    }

    @Test
    fun miniMax_urlPayloadAndHexDecoding() {
        assertEquals("https://api.minimaxi.com/v1/t2a_v2", resolveMiniMaxT2aUrl(""))
        assertEquals("https://api.minimax.io/v1/t2a_v2", resolveMiniMaxT2aUrl("https://api.minimax.io"))
        assertEquals("https://api.minimax.io/v1/t2a_v2", resolveMiniMaxT2aUrl("https://api.minimax.io/v1"))
        assertEquals(
            "https://custom.proxy/v1/t2a_v2",
            resolveMiniMaxT2aUrl("https://custom.proxy/v1/t2a_v2"),
        )

        val payload =
            JsonParser.parseString(
                buildMiniMaxT2aPayload("speech-2.8-turbo", "Chinese (Mandarin)_News_Anchor", "早安")
            ).asJsonObject
        assertEquals("speech-2.8-turbo", payload.get("model").asString)
        assertEquals(false, payload.get("stream").asBoolean)
        assertEquals(
            "Chinese (Mandarin)_News_Anchor",
            payload.getAsJsonObject("voice_setting").get("voice_id").asString,
        )

        val okJson = """{"data":{"audio":"494433030000"},"base_resp":{"status_code":0,"status_msg":"success"}}"""
        val decoded = parseMiniMaxT2aAudioHex(okJson)
        assertEquals(6, decoded.size)
        assertEquals(0x49.toByte(), decoded[0])
        assertEquals(0x44.toByte(), decoded[1])
        assertEquals(0x33.toByte(), decoded[2])

        val errJson = """{"base_resp":{"status_code":1004,"status_msg":"invalid api key"}}"""
        try {
            parseMiniMaxT2aAudioHex(errJson)
            fail("Expected exception for non-zero MiniMax status_code")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("1004"))
        }
    }

    @Test
    fun gemini_routingPayloadExtractionAndPcmWavWrapping() {
        assertTrue(isGeminiInteractionsModel("gemini-3.8-flash-lite-tts"))
        assertFalse(isGeminiInteractionsModel("gemini-2.5-flash-preview-tts"))

        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/interactions",
            resolveGeminiTtsUrl("", "gemini-3.8-flash-lite-tts"),
        )
        assertEquals(
            "https://proxy.example.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent",
            resolveGeminiTtsUrl("https://proxy.example.com/v1beta/", "gemini-2.5-flash-preview-tts"),
        )

        // Interactions response containing a complete WAV file
        val fakeWav = wrapPcm16MonoAsWav(byteArrayOf(1, 2, 3, 4), sampleRate = 24_000)
        val wavB64 = Base64.getEncoder().encodeToString(fakeWav)
        val interactionsJson =
            """{"steps":[{"type":"model_output","content":[{"type":"audio","mime_type":"audio/wav","data":"$wavB64"}]}]}"""
        val (intBytes, intMime) = extractGeminiAudioBytes(interactionsJson)
        val (playableInt, intExt) = ensurePlayableGeminiAudio(intBytes, intMime)
        assertEquals("wav", intExt)
        assertEquals(fakeWav.size, playableInt.size)

        // generateContent response containing headerless raw PCM
        val rawPcm = ByteArray(100) { it.toByte() }
        val pcmB64 = Base64.getEncoder().encodeToString(rawPcm)
        val genContentJson =
            """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"$pcmB64"}}]}}]}"""
        val (pcmBytes, pcmMime) = extractGeminiAudioBytes(genContentJson)
        val (wrappedWav, pcmExt) = ensurePlayableGeminiAudio(pcmBytes, pcmMime)
        assertEquals("wav", pcmExt)
        assertEquals(44 + rawPcm.size, wrappedWav.size)
        assertEquals("RIFF", String(wrappedWav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wrappedWav, 8, 4, Charsets.US_ASCII))
        assertEquals("data", String(wrappedWav, 36, 4, Charsets.US_ASCII))
    }

    @Test
    fun elevenLabs_urlsAndVoicesParsing() {
        assertEquals(
            "https://api.elevenlabs.io/v1/text-to-speech/JBFqnCBsd6RMkjVDRZzb?output_format=mp3_44100_128",
            resolveElevenLabsTtsUrl("", "JBFqnCBsd6RMkjVDRZzb"),
        )
        assertEquals(
            "https://proxy.example.com/v1/voices",
            resolveElevenLabsVoicesUrl("https://proxy.example.com/v1/"),
        )

        val voicesJson =
            """
            {
              "voices": [
                {"voice_id":"v1","name":"George","category":"premade","labels":{"gender":"male","language":"en"}},
                {"voice_id":"v2","name":"Lin","category":"cloned","labels":{}}
              ]
            }
            """.trimIndent()
        val parsed = parseElevenLabsVoicesJson(voicesJson)
        assertEquals(2, parsed.size)
        assertEquals("v1", parsed[0].shortName)
        assertEquals("George", parsed[0].localName)
        assertEquals("en", parsed[0].locale)
        assertEquals("male", parsed[0].gender)
        assertEquals("cloned", parsed[1].gender)
    }

    @Test
    fun usageStats_excludesNonAzureProvidersFromAzureFreeQuota() {
        assertTrue(isAzureTtsUsageRegion("eastasia"))
        assertTrue(isAzureTtsUsageRegion("japaneast"))
        assertFalse(isAzureTtsUsageRegion("openai:api.openai.com"))
        assertFalse(isAzureTtsUsageRegion("minimax"))
        assertFalse(isAzureTtsUsageRegion("gemini"))
        assertFalse(isAzureTtsUsageRegion("elevenlabs"))

        val now = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse("2027-01-02")!!.time
        val snapshot =
            AiUsageSnapshot(
                ttsBuckets =
                    listOf(
                        TtsUsageBucket("2027-01-02", "eastasia", "zh-CN-XiaoxiaoNeural", 1, 1000L),
                        TtsUsageBucket("2027-01-02", "openai:api.siliconflow.cn", "alex", 2, 2500L),
                        TtsUsageBucket("2027-01-02", "minimax", "News_Anchor", 1, 800L),
                        TtsUsageBucket("2027-01-02", "gemini", "Kore", 1, 700L),
                    )
            )
        val summary = summarizeAiUsage(snapshot, AiUsageTimeRange.THIS_MONTH, now)
        assertEquals(5_000L, summary.ttsSynthesizedChars)
        assertEquals(1_000L, summary.azureMonthlyCharsUsed)
    }

    @Test
    fun redactOnlineTtsProviderConfigsJson_redactsApiKeysAndPreservesOtherFields() {
        val raw =
            """
            {
              "minimax": {"endpoint": "https://api.minimaxi.com", "apiKey": "mm-secret", "model": "speech-2.8-turbo", "voiceName": "Chinese (Mandarin)_News_Anchor"},
              "openai_compatible": {"endpoint": "http://127.0.0.1:8880/v1", "apiKey": "", "model": "kokoro"}
            }
            """.trimIndent()
        val redacted =
            JsonParser.parseString(
                me.ash.reader.ui.ext.redactOnlineTtsProviderConfigsJson(raw)
            ).asJsonObject
        val minimax = redacted.getAsJsonObject("minimax")
        assertEquals("[REDACTED]", minimax.get("apiKey").asString)
        assertEquals("https://api.minimaxi.com", minimax.get("endpoint").asString)
        assertEquals("speech-2.8-turbo", minimax.get("model").asString)
        assertEquals("Chinese (Mandarin)_News_Anchor", minimax.get("voiceName").asString)
        val openai = redacted.getAsJsonObject("openai_compatible")
        assertEquals("", openai.get("apiKey").asString)
        assertEquals("kokoro", openai.get("model").asString)
    }

    @Test
    fun xiaomiMiMo_urlPayloadAudioExtractionPresetReuseAndUsageExclusion() {
        assertEquals(
            "https://api.xiaomimimo.com/v1/chat/completions",
            resolveXiaomiMiMoTtsUrl(""),
        )
        assertEquals(
            "https://api.xiaomimimo.com/v1/chat/completions",
            resolveXiaomiMiMoTtsUrl("https://api.xiaomimimo.com/v1/"),
        )
        assertEquals(
            "https://proxy.example.com/v1/chat/completions",
            resolveXiaomiMiMoTtsUrl("https://proxy.example.com"),
        )
        assertEquals(
            "https://proxy.example.com/v1/chat/completions",
            resolveXiaomiMiMoTtsUrl("https://proxy.example.com/v1/chat/completions"),
        )

        val withoutStyle =
            JsonParser.parseString(
                buildXiaomiMiMoTtsPayload("mimo-v2.5-tts", "冰糖", "早上好")
            ).asJsonObject
        assertEquals("mimo-v2.5-tts", withoutStyle.get("model").asString)
        assertEquals(false, withoutStyle.get("stream").asBoolean)
        assertEquals("mp3", withoutStyle.getAsJsonObject("audio").get("format").asString)
        assertEquals("冰糖", withoutStyle.getAsJsonObject("audio").get("voice").asString)
        val msgsNoStyle = withoutStyle.getAsJsonArray("messages")
        assertEquals(1, msgsNoStyle.size())
        assertEquals("assistant", msgsNoStyle[0].asJsonObject.get("role").asString)
        assertEquals("早上好", msgsNoStyle[0].asJsonObject.get("content").asString)

        val withStyle =
            JsonParser.parseString(
                buildXiaomiMiMoTtsPayload("mimo-v2.5-tts", "白桦", "今日要闻", "沉稳新闻播音腔")
            ).asJsonObject
        val msgsWithStyle = withStyle.getAsJsonArray("messages")
        assertEquals(2, msgsWithStyle.size())
        assertEquals("user", msgsWithStyle[0].asJsonObject.get("role").asString)
        assertEquals("沉稳新闻播音腔", msgsWithStyle[0].asJsonObject.get("content").asString)
        assertEquals("assistant", msgsWithStyle[1].asJsonObject.get("role").asString)
        assertEquals("今日要闻", msgsWithStyle[1].asJsonObject.get("content").asString)

        val expectedBytes = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x01)
        val b64 = Base64.getEncoder().encodeToString(expectedBytes)
        val okJson =
            """{"choices":[{"message":{"role":"assistant","content":"","audio":{"id":"a1","data":"$b64"}}}]}"""
        val decoded = extractXiaomiMiMoAudioBytes(okJson)
        assertEquals(expectedBytes.toList(), decoded.toList())

        val errJson = """{"error":{"message":"invalid voice id"}}"""
        try {
            extractXiaomiMiMoAudioBytes(errJson)
            fail("Expected exception for Xiaomi MiMo error payload")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("invalid voice id"))
        }

        val mimoPreset =
            AiConfigPreset(
                id = "preset-mimo",
                name = "MiMo",
                baseUrl = "https://api.xiaomimimo.com/v1",
                apiKey = "mimo-key-123",
                model = "mimo-v2.5",
                provider = "Custom",
            )
        val config =
            AzureTtsConfig(enabled = true, provider = OnlineTtsProvider.XIAOMI_MIMO)
                .updateProfile {
                    it.copy(reuseAiPresetId = "preset-mimo", model = "mimo-v2.5-tts", voiceName = "冰糖")
                }
        assertEquals("https://api.xiaomimimo.com/v1", config.resolveEffectiveEndpoint(listOf(mimoPreset)))
        assertEquals("mimo-key-123", config.resolveEffectiveApiKey(listOf(mimoPreset)))
        assertTrue(config.isConfiguredFor(listOf(mimoPreset)))
        assertTrue(config.appliesTo(TtsQueueContentType.DailyBrief, listOf(mimoPreset)))
        assertEquals("xiaomi_mimo", buildUsageRegionTag(OnlineTtsProvider.XIAOMI_MIMO, config.resolveEffectiveEndpoint(listOf(mimoPreset))))
        assertFalse(isAzureTtsUsageRegion("xiaomi_mimo"))
    }

    @Test
    fun usageStats_groupsOnlineTtsUsageByProviderWithoutMixingAzureQuota() {
        assertEquals("azure", resolveTtsUsageProviderId("eastasia"))
        assertEquals("xiaomi_mimo", resolveTtsUsageProviderId("xiaomi_mimo"))
        assertEquals("openai_compatible", resolveTtsUsageProviderId("openai:api.siliconflow.cn"))
        assertEquals("minimax", resolveTtsUsageProviderId("minimax"))
        assertEquals("gemini", resolveTtsUsageProviderId("gemini"))
        assertEquals("elevenlabs", resolveTtsUsageProviderId("elevenlabs"))

        val now = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse("2027-01-02")!!.time
        val snapshot =
            AiUsageSnapshot(
                ttsBuckets =
                    listOf(
                        TtsUsageBucket("2027-01-02", "eastasia", "zh-CN-XiaoxiaoNeural", 1, 1000L, 1, 200L),
                        TtsUsageBucket("2027-01-02", "xiaomi_mimo", "冰糖", 2, 1800L, 1, 300L),
                        TtsUsageBucket("2027-01-02", "xiaomi_mimo", "白桦", 1, 700L, 0, 0L),
                        TtsUsageBucket("2027-01-02", "openai:api.siliconflow.cn", "alex", 1, 500L, 0, 0L),
                    )
            )
        val summary = summarizeAiUsage(snapshot, AiUsageTimeRange.THIS_MONTH, now)
        assertEquals(4_000L, summary.ttsSynthesizedChars)
        assertEquals(1_000L, summary.azureMonthlyCharsUsed)
        assertEquals(3, summary.ttsByProvider.size)

        assertEquals("xiaomi_mimo", summary.ttsByProvider[0].providerId)
        assertEquals(2_500L, summary.ttsByProvider[0].synthesizedChars)
        assertEquals(3L, summary.ttsByProvider[0].requestCount)
        assertEquals(300L, summary.ttsByProvider[0].cacheSavedChars)

        assertEquals("azure", summary.ttsByProvider[1].providerId)
        assertEquals(1_000L, summary.ttsByProvider[1].synthesizedChars)
        assertEquals(1L, summary.ttsByProvider[1].requestCount)

        assertEquals("openai_compatible", summary.ttsByProvider[2].providerId)
        assertEquals(500L, summary.ttsByProvider[2].synthesizedChars)

        val todayBucket = summary.ttsSeries.firstOrNull { it.key == "2027-01-02" }
        assertEquals(3, todayBucket?.byProvider?.size)
        assertEquals("xiaomi_mimo", todayBucket?.byProvider?.first()?.providerId)
    }

    @Test
    fun usageStats_groupsLlmByProviderAndTtsByModelWithLegacyFallbacks() {
        assertEquals("deepseek", resolveLlmUsageProvider("https://api.deepseek.com/v1"))
        assertEquals("xiaomi_mimo", resolveLlmUsageProvider("https://api.xiaomimimo.com/v1"))
        assertEquals("siliconflow", resolveLlmUsageProvider("https://api.siliconflow.cn/v1"))
        assertEquals("dashscope", resolveLlmUsageProvider("https://dashscope.aliyuncs.com/compatible-mode/v1"))
        assertEquals("volcengine", resolveLlmUsageProvider("https://ark.cn-beijing.volces.com/api/v3"))
        assertEquals("relay.example.com", resolveLlmUsageProvider("https://relay.example.com/v1"))
        assertEquals("", resolveLlmUsageProvider(""))

        val now = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse("2027-01-02")!!.time
        val snapshot =
            AiUsageSnapshot(
                llmBuckets =
                    listOf(
                        LlmUsageBucket("2027-01-02", AiUsageFeature.SUMMARY, "deepseek-chat", 2, 1000L, 500L, 0L, "deepseek"),
                        LlmUsageBucket("2027-01-02", AiUsageFeature.SUMMARY, "deepseek-chat", 1, 800L, 400L, 0L, "siliconflow"),
                        LlmUsageBucket("2027-01-02", AiUsageFeature.CHAT, "legacy-model", 1, 200L, 100L, 0L, ""),
                    ),
                ttsBuckets =
                    listOf(
                        TtsUsageBucket("2027-01-02", "eastasia", "zh-CN-XiaoxiaoNeural", 1, 1000L, 0, 0L, ""),
                        TtsUsageBucket("2027-01-02", "xiaomi_mimo", "冰糖", 2, 1500L, 1, 200L, "mimo-v2.5-tts"),
                        TtsUsageBucket("2027-01-02", "xiaomi_mimo", "白桦", 1, 700L, 0, 0L, "mimo-v2.5-tts"),
                        TtsUsageBucket("2027-01-02", "xiaomi_mimo", "冰糖", 1, 300L, 0, 0L, "mimo-v2-tts"),
                    ),
            )
        val summary = summarizeAiUsage(snapshot, AiUsageTimeRange.THIS_MONTH, now)

        assertEquals(3, summary.byProvider.size)
        assertEquals("deepseek", summary.byProvider[0].provider)
        assertEquals(1_500L, summary.byProvider[0].totalTokens)
        assertEquals("siliconflow", summary.byProvider[1].provider)
        assertEquals(1_200L, summary.byProvider[1].totalTokens)
        assertEquals("", summary.byProvider[2].provider)
        assertEquals(300L, summary.byProvider[2].totalTokens)

        val todayLlm = summary.llmSeries.firstOrNull { it.key == "2027-01-02" }
        assertEquals(3, todayLlm?.byProvider?.size)

        assertEquals(3, summary.ttsByModel.size)
        assertEquals("mimo-v2.5-tts", summary.ttsByModel[0].model)
        assertEquals(2_200L, summary.ttsByModel[0].synthesizedChars)
        assertEquals(3L, summary.ttsByModel[0].requestCount)
        assertEquals("Azure Neural", summary.ttsByModel[1].model)
        assertEquals(1_000L, summary.ttsByModel[1].synthesizedChars)
        assertEquals("mimo-v2-tts", summary.ttsByModel[2].model)
        assertEquals(300L, summary.ttsByModel[2].synthesizedChars)
    }

    @Test
    fun ttsParsers_handleJsonNullDeduplicateVoicesAndMimeBase64() {
        val elevenWithNullAndDup =
            """
            {
              "voices": [
                {"voice_id":"v1","name":"Custom","labels":null,"category":null},
                {"voice_id":"v1","name":"Duplicate","labels":{"language":null,"gender":null}}
              ]
            }
            """.trimIndent()
        val elVoices = parseElevenLabsVoicesJson(elevenWithNullAndDup)
        assertEquals(1, elVoices.size)
        assertEquals("v1", elVoices.first().shortName)
        assertEquals("multilingual", elVoices.first().locale)

        val geminiWithNullAndDup =
            """
            {
              "voices": [
                {"id":"Kore","displayName":null,"description":null,"language_code":null},
                {"id":"Kore","displayName":"Kore Dup"}
              ]
            }
            """.trimIndent()
        val gVoices = parseGeminiVoicesJson(geminiWithNullAndDup)
        assertEquals(1, gVoices.size)
        assertEquals("Kore", gVoices.first().shortName)

        // Line-wrapped base64 in MiMo & Gemini
        val sampleBytes = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x00, 0x00, 0x01, 0x02)
        val b64 = java.util.Base64.getEncoder().encodeToString(sampleBytes)
        val wrapped = b64.chunked(4).joinToString("\n")
        val mimoJson = """{"choices":[{"message":{"audio":{"data":"$wrapped"}}}]}"""
        assertTrue(sampleBytes.contentEquals(extractXiaomiMiMoAudioBytes(mimoJson)))

        val geminiJson = """{"outputs":[{"type":"audio","mime_type":null,"data":"$wrapped"}]}"""
        val (gAudio, gMime) = extractGeminiAudioBytes(geminiJson)
        assertTrue(sampleBytes.contentEquals(gAudio))
        assertEquals("audio/wav", gMime)

        // MiniMax error with null status_msg / null data
        val miniMaxNullErr = runCatching {
            parseMiniMaxT2aAudioHex("""{"base_resp":{"status_code":1001,"status_msg":null},"data":null}""")
        }
        assertTrue(miniMaxNullErr.isFailure)
        assertTrue(miniMaxNullErr.exceptionOrNull()?.message?.contains("1001") == true)
    }

    @Test
    fun validateBinaryAudioResponse_andResolveOpenAiModelsBaseUrl() {
        assertEquals(
            "https://my.proxy/v1",
            resolveOpenAiModelsBaseUrl("https://my.proxy/v1/audio/speech"),
        )
        assertEquals(
            "https://my.proxy/v1",
            resolveOpenAiModelsBaseUrl("https://my.proxy/v1/"),
        )

        val jsonErr = runCatching {
            validateBinaryAudioResponse("""{"error":"quota exceeded"}""".toByteArray(), "application/json")
        }
        assertTrue(jsonErr.isFailure)

        val htmlErr = runCatching {
            validateBinaryAudioResponse("<html><body>502 Bad Gateway</body></html>".toByteArray(), "audio/mpeg")
        }
        assertTrue(htmlErr.isFailure)

        val validMp3 = byteArrayOf(0x49, 0x44, 0x33, 0x03, 0x00, 0x00, 0x00, 0x00)
        validateBinaryAudioResponse(validMp3, "audio/mpeg")
    }

    @Test
    fun redactOnlineTtsProviderConfigsJson_failsClosedOnMalformedJson() {
        assertEquals(
            "[REDACTED]",
            me.ash.reader.ui.ext.redactOnlineTtsProviderConfigsJson("{malformed-json-with-sk-secret"),
        )
        assertEquals(
            "[REDACTED]",
            me.ash.reader.ui.ext.redactAiConfigPresetsJson("not-a-json-array-sk-secret"),
        )
    }
}
