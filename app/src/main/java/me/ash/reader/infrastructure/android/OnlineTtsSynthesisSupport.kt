package me.ash.reader.infrastructure.android

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URI
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import me.ash.reader.infrastructure.preference.OnlineTtsProvider

val BUILTIN_OPENAI_COMPATIBLE_MODELS: List<String> =
    listOf(
        "gpt-4o-mini-tts",
        "tts-1",
        "tts-1-hd",
        "FunAudioLLM/CosyVoice2-0.5B",
        "IndexTeam/IndexTTS-2",
        "fnlp/MOSS-TTSD-v0.5",
    )

val BUILTIN_MINIMAX_MODELS: List<String> =
    listOf(
        "speech-2.8-turbo",
        "speech-2.8-hd",
        "speech-2.6-turbo",
        "speech-2.6-hd",
        "speech-02-turbo",
        "speech-02-hd",
    )

val BUILTIN_GEMINI_TTS_MODELS: List<String> =
    listOf(
        "gemini-3.8-flash-lite-tts",
        "gemini-3.8-flash-tts",
        "gemini-2.5-flash-preview-tts",
        "gemini-2.5-pro-preview-tts",
        "gemini-3.1-flash-tts-preview",
    )

val BUILTIN_ELEVENLABS_MODELS: List<String> =
    listOf(
        "eleven_multilingual_v2",
        "eleven_flash_v2_5",
        "eleven_turbo_v2_5",
        "eleven_v3",
    )

val BUILTIN_XIAOMI_MIMO_MODELS: List<String> =
    listOf(
        "mimo-v2.5-tts",
        "mimo-v2-tts",
    )

val BUILTIN_OPENAI_COMPATIBLE_VOICES: List<AzureVoiceInfo> =
    listOf(
        AzureVoiceInfo("coral", "Coral", "Coral", "multilingual", "OpenAI"),
        AzureVoiceInfo("nova", "Nova", "Nova", "multilingual", "OpenAI"),
        AzureVoiceInfo("alloy", "Alloy", "Alloy", "multilingual", "OpenAI"),
        AzureVoiceInfo("ash", "Ash", "Ash", "multilingual", "OpenAI"),
        AzureVoiceInfo("ballad", "Ballad", "Ballad", "multilingual", "OpenAI"),
        AzureVoiceInfo("echo", "Echo", "Echo", "multilingual", "OpenAI"),
        AzureVoiceInfo("fable", "Fable", "Fable", "multilingual", "OpenAI"),
        AzureVoiceInfo("onyx", "Onyx", "Onyx", "multilingual", "OpenAI"),
        AzureVoiceInfo("sage", "Sage", "Sage", "multilingual", "OpenAI"),
        AzureVoiceInfo("shimmer", "Shimmer", "Shimmer", "multilingual", "OpenAI"),
        AzureVoiceInfo("verse", "Verse", "Verse", "multilingual", "OpenAI"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:alex", "Alex (CosyVoice2)", "Alex", "zh-CN", "Male"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:anna", "Anna (CosyVoice2)", "Anna", "zh-CN", "Female"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:bella", "Bella (CosyVoice2)", "Bella", "zh-CN", "Female"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:benjamin", "Benjamin (CosyVoice2)", "Benjamin", "zh-CN", "Male"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:charles", "Charles (CosyVoice2)", "Charles", "zh-CN", "Male"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:claire", "Claire (CosyVoice2)", "Claire", "zh-CN", "Female"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:david", "David (CosyVoice2)", "David", "zh-CN", "Male"),
        AzureVoiceInfo("FunAudioLLM/CosyVoice2-0.5B:diana", "Diana (CosyVoice2)", "Diana", "zh-CN", "Female"),
    )

val BUILTIN_MINIMAX_VOICES: List<AzureVoiceInfo> =
    listOf(
        AzureVoiceInfo("Chinese (Mandarin)_News_Anchor", "新闻女声", "News Anchor", "zh-CN", "Female"),
        AzureVoiceInfo("Chinese (Mandarin)_Warm_Bestie", "温暖闺蜜", "Warm Bestie", "zh-CN", "Female"),
        AzureVoiceInfo("Chinese (Mandarin)_Gentleman", "温润男声", "Gentleman", "zh-CN", "Male"),
        AzureVoiceInfo("Chinese (Mandarin)_Radio_Host", "电台主播", "Radio Host", "zh-CN", "Male"),
        AzureVoiceInfo("Chinese (Mandarin)_Lyrical_Voice", "抒情女声", "Lyrical Voice", "zh-CN", "Female"),
        AzureVoiceInfo("male-qn-qingse", "青涩青年", "Qingse Youth", "zh-CN", "Male"),
        AzureVoiceInfo("male-qn-jingying", "精英青年", "Elite Youth", "zh-CN", "Male"),
        AzureVoiceInfo("female-shaonv", "少女音色", "Young Girl", "zh-CN", "Female"),
        AzureVoiceInfo("female-yujie", "御姐音色", "Mature Woman", "zh-CN", "Female"),
        AzureVoiceInfo("presenter_male", "男性主持人", "Male Presenter", "zh-CN", "Male"),
        AzureVoiceInfo("presenter_female", "女性主持人", "Female Presenter", "zh-CN", "Female"),
        AzureVoiceInfo("audiobook_male_1", "有声书男声", "Audiobook Male", "zh-CN", "Male"),
        AzureVoiceInfo("audiobook_female_1", "有声书女声", "Audiobook Female", "zh-CN", "Female"),
    )

val BUILTIN_GEMINI_VOICES: List<AzureVoiceInfo> =
    listOf(
        AzureVoiceInfo("Kore", "Kore (Firm)", "Kore", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Puck", "Puck (Upbeat)", "Puck", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Charon", "Charon (Informative)", "Charon", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Zephyr", "Zephyr (Bright)", "Zephyr", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Fenrir", "Fenrir (Excitable)", "Fenrir", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Leda", "Leda (Youthful)", "Leda", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Aoede", "Aoede (Breezy)", "Aoede", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Orus", "Orus (Firm)", "Orus", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Callirrhoe", "Callirrhoe (Easy-going)", "Callirrhoe", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Autonoe", "Autonoe (Bright)", "Autonoe", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Enceladus", "Enceladus (Breathy)", "Enceladus", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Iapetus", "Iapetus (Clear)", "Iapetus", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Umbriel", "Umbriel (Easy-going)", "Umbriel", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Algieba", "Algieba (Smooth)", "Algieba", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Despina", "Despina (Smooth)", "Despina", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Erinome", "Erinome (Clear)", "Erinome", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Algenib", "Algenib (Gravelly)", "Algenib", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Rasalgethi", "Rasalgethi (Informative)", "Rasalgethi", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Laomedeia", "Laomedeia (Upbeat)", "Laomedeia", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Achernar", "Achernar (Soft)", "Achernar", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Alnilam", "Alnilam (Firm)", "Alnilam", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Schedar", "Schedar (Even)", "Schedar", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Gacrux", "Gacrux (Mature)", "Gacrux", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Pulcherrima", "Pulcherrima (Forward)", "Pulcherrima", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Achird", "Achird (Friendly)", "Achird", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Zubenelgenubi", "Zubenelgenubi (Casual)", "Zubenelgenubi", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Vindemiatrix", "Vindemiatrix (Gentle)", "Vindemiatrix", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Sadachbia", "Sadachbia (Lively)", "Sadachbia", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Sadaltager", "Sadaltager (Knowledgeable)", "Sadaltager", "multilingual", "Prebuilt"),
        AzureVoiceInfo("Sulafat", "Sulafat (Warm)", "Sulafat", "multilingual", "Prebuilt"),
    )

val BUILTIN_ELEVENLABS_VOICES: List<AzureVoiceInfo> =
    listOf(
        AzureVoiceInfo("JBFqnCBsd6RMkjVDRZzb", "George", "George", "multilingual", "Male"),
        AzureVoiceInfo("EXAVITQu4vr4xnSDxMaL", "Sarah", "Sarah", "multilingual", "Female"),
        AzureVoiceInfo("21m00Tcm4TlvDq8ikWAM", "Rachel", "Rachel", "multilingual", "Female"),
        AzureVoiceInfo("pNInz6obpgDQGcFmaJgB", "Adam", "Adam", "multilingual", "Male"),
        AzureVoiceInfo("Xb7hH8MSUJpSbSDYk0k2", "Alice", "Alice", "multilingual", "Female"),
        AzureVoiceInfo("nPczCjzI2devNBz1zQrb", "Brian", "Brian", "multilingual", "Male"),
        AzureVoiceInfo("cjVigY5qzO86Huf0OWal", "Eric", "Eric", "multilingual", "Male"),
        AzureVoiceInfo("XrExE9yKIg1WjnnlVkGX", "Matilda", "Matilda", "multilingual", "Female"),
    )

val BUILTIN_XIAOMI_MIMO_VOICES: List<AzureVoiceInfo> =
    listOf(
        AzureVoiceInfo("mimo_default", "MiMo 默认", "MiMo Default", "multilingual", "Default"),
        AzureVoiceInfo("冰糖", "冰糖 · 清澈甜美", "Bingtang", "zh-CN", "Female"),
        AzureVoiceInfo("茉莉", "茉莉 · 温柔知性", "Moli", "zh-CN", "Female"),
        AzureVoiceInfo("苏打", "苏打 · 清爽阳光", "Suda", "zh-CN", "Male"),
        AzureVoiceInfo("白桦", "白桦 · 沉稳权威", "Baihua", "zh-CN", "Male"),
        AzureVoiceInfo("Mia", "Mia", "Mia", "en-US", "Female"),
        AzureVoiceInfo("Chloe", "Chloe", "Chloe", "en-US", "Female"),
        AzureVoiceInfo("Milo", "Milo", "Milo", "en-US", "Male"),
        AzureVoiceInfo("Dean", "Dean", "Dean", "en-US", "Male"),
    )

fun builtinModelsFor(provider: OnlineTtsProvider): List<String> =
    when (provider) {
        OnlineTtsProvider.AZURE -> emptyList()
        OnlineTtsProvider.OPENAI_COMPATIBLE -> BUILTIN_OPENAI_COMPATIBLE_MODELS
        OnlineTtsProvider.MINIMAX -> BUILTIN_MINIMAX_MODELS
        OnlineTtsProvider.GEMINI -> BUILTIN_GEMINI_TTS_MODELS
        OnlineTtsProvider.ELEVENLABS -> BUILTIN_ELEVENLABS_MODELS
        OnlineTtsProvider.XIAOMI_MIMO -> BUILTIN_XIAOMI_MIMO_MODELS
    }

fun builtinVoicesFor(provider: OnlineTtsProvider): List<AzureVoiceInfo> =
    when (provider) {
        OnlineTtsProvider.AZURE -> BUILTIN_AZURE_VOICES
        OnlineTtsProvider.OPENAI_COMPATIBLE -> BUILTIN_OPENAI_COMPATIBLE_VOICES
        OnlineTtsProvider.MINIMAX -> BUILTIN_MINIMAX_VOICES
        OnlineTtsProvider.GEMINI -> BUILTIN_GEMINI_VOICES
        OnlineTtsProvider.ELEVENLABS -> BUILTIN_ELEVENLABS_VOICES
        OnlineTtsProvider.XIAOMI_MIMO -> BUILTIN_XIAOMI_MIMO_VOICES
    }

internal fun resolveOpenAiSpeechUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/').ifEmpty { OnlineTtsProvider.OPENAI_COMPATIBLE.defaultEndpoint }
    return if (trimmed.endsWith("/audio/speech", ignoreCase = true)) {
        trimmed
    } else {
        "$trimmed/audio/speech"
    }
}

internal fun buildOpenAiSpeechPayload(
    model: String,
    voice: String,
    text: String,
    instructions: String = "",
): String {
    val root = JsonObject()
    root.addProperty("model", model.trim())
    root.addProperty("voice", voice.trim())
    root.addProperty("input", text)
    root.addProperty("response_format", "mp3")
    val style = instructions.trim()
    if (style.isNotEmpty()) {
        root.addProperty("instructions", style)
    }
    return root.toString()
}

internal fun resolveMiniMaxT2aUrl(endpoint: String): String {
    val trimmed = endpoint.trim().trimEnd('/').ifEmpty { OnlineTtsProvider.MINIMAX.defaultEndpoint }
    return when {
        trimmed.endsWith("/t2a_v2", ignoreCase = true) -> trimmed
        trimmed.endsWith("/v1", ignoreCase = true) -> "$trimmed/t2a_v2"
        else -> "$trimmed/v1/t2a_v2"
    }
}

internal fun buildMiniMaxT2aPayload(
    model: String,
    voiceId: String,
    text: String,
): String {
    val voiceSetting =
        JsonObject().apply {
            addProperty("voice_id", voiceId.trim())
            addProperty("speed", 1.0)
            addProperty("vol", 1.0)
            addProperty("pitch", 0)
        }
    val audioSetting =
        JsonObject().apply {
            addProperty("sample_rate", 32000)
            addProperty("bitrate", 128000)
            addProperty("format", "mp3")
            addProperty("channel", 1)
        }
    return JsonObject().apply {
        addProperty("model", model.trim())
        addProperty("text", text)
        addProperty("stream", false)
        add("voice_setting", voiceSetting)
        add("audio_setting", audioSetting)
    }.toString()
}

internal fun resolveOpenAiModelsBaseUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/')
    if (trimmed.isEmpty()) return OnlineTtsProvider.OPENAI_COMPATIBLE.defaultEndpoint
    return trimmed.replace(Regex("/audio/speech$", RegexOption.IGNORE_CASE), "").trimEnd('/')
}

internal fun validateBinaryAudioResponse(bytes: ByteArray, contentType: String?) {
    val lowerType = contentType?.lowercase().orEmpty()
    val looksLikeTextType =
        lowerType.contains("json") ||
            lowerType.contains("text/") ||
            lowerType.contains("xml") ||
            lowerType.contains("html")
    val preview =
        String(bytes, 0, bytes.size.coerceAtMost(256), Charsets.UTF_8)
            .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
    val looksLikeTextBody =
        preview.startsWith("{") ||
            preview.startsWith("[") ||
            preview.startsWith("<")
    if (looksLikeTextType || looksLikeTextBody) {
        val snippet = preview.replace(Regex("\\s+"), " ").take(160)
        error("Server returned non-audio response: ${snippet.ifBlank { contentType ?: "unknown" }}")
    }
}

private fun JsonObject.optString(key: String): String? =
    runCatching {
        val el = get(key) ?: return@runCatching null
        if (el.isJsonNull || !el.isJsonPrimitive) null else el.asString
    }.getOrNull()

private fun JsonObject.optInt(key: String): Int? =
    runCatching {
        val el = get(key) ?: return@runCatching null
        if (el.isJsonNull || !el.isJsonPrimitive) null else el.asInt
    }.getOrNull()

private fun JsonObject.optObject(key: String): JsonObject? {
    val el = get(key) ?: return null
    return if (el.isJsonObject) el.asJsonObject else null
}

private fun JsonObject.optArray(key: String): JsonArray? {
    val el = get(key) ?: return null
    return if (el.isJsonArray) el.asJsonArray else null
}

internal fun parseMiniMaxT2aAudioHex(responseJson: String): ByteArray {
    val root =
        runCatching { JsonParser.parseString(responseJson) }
            .getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: error("MiniMax returned invalid JSON")
    val baseResp = root.optObject("base_resp")
    if (baseResp != null) {
        val statusCode = baseResp.optInt("status_code") ?: 0
        if (statusCode != 0) {
            val statusMsg = baseResp.optString("status_msg").orEmpty()
            error("MiniMax error $statusCode: ${statusMsg.ifBlank { "TTS failed" }}")
        }
    }
    val hex = root.optObject("data")?.optString("audio")?.trim().orEmpty()
    if (hex.isEmpty()) error("MiniMax returned empty audio data")
    return decodeHexString(hex)
}

internal fun decodeHexString(hex: String): ByteArray {
    val clean = hex.trim()
    if (clean.length % 2 != 0) error("Invalid hex audio length: ${clean.length}")
    val out = ByteArray(clean.length / 2)
    var i = 0
    while (i < clean.length) {
        val high = clean[i].digitToIntOrNull(16) ?: error("Invalid hex character at $i")
        val low = clean[i + 1].digitToIntOrNull(16) ?: error("Invalid hex character at ${i + 1}")
        out[i / 2] = ((high shl 4) or low).toByte()
        i += 2
    }
    return out
}

internal fun isGeminiInteractionsModel(model: String): Boolean =
    model.contains("3.8", ignoreCase = true)

private fun normalizeGeminiBaseUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/').ifEmpty { OnlineTtsProvider.GEMINI.defaultEndpoint }
    return trimmed.removeSuffix("/v1beta").removeSuffix("/v1").trimEnd('/')
}

internal fun resolveGeminiTtsUrl(baseUrl: String, model: String): String {
    val base = normalizeGeminiBaseUrl(baseUrl)
    val cleanModel = model.trim().removePrefix("models/")
    return if (isGeminiInteractionsModel(cleanModel)) {
        "$base/v1beta/interactions"
    } else {
        "$base/v1beta/models/${URLEncoder.encode(cleanModel, "UTF-8")}:generateContent"
    }
}

internal fun resolveGeminiVoicesUrl(baseUrl: String): String =
    "${normalizeGeminiBaseUrl(baseUrl)}/v1beta/voices"

internal fun buildGeminiInteractionsPayload(
    model: String,
    voiceName: String,
    text: String,
    style: String = "",
): String {
    val textContent =
        JsonObject().apply {
            addProperty("type", "text")
            addProperty("text", text)
            val trimmedStyle = style.trim()
            if (trimmedStyle.isNotEmpty()) {
                val annotation =
                    JsonObject().apply {
                        addProperty("type", "speech_metadata")
                        addProperty("style", trimmedStyle)
                    }
                add("annotations", JsonArray().apply { add(annotation) })
            }
        }
    val userInput =
        JsonObject().apply {
            addProperty("type", "user_input")
            add("content", JsonArray().apply { add(textContent) })
        }
    val responseFormat = JsonObject().apply { addProperty("type", "audio") }
    val speechConfig =
        JsonArray().apply {
            add(JsonObject().apply { addProperty("voice", voiceName.trim()) })
        }
    val generationConfig = JsonObject().apply { add("speech_config", speechConfig) }
    return JsonObject().apply {
        addProperty("model", model.trim())
        add("input", JsonArray().apply { add(userInput) })
        add("response_format", responseFormat)
        add("generation_config", generationConfig)
    }.toString()
}

internal fun buildGeminiGenerateContentPayload(
    voiceName: String,
    text: String,
    style: String = "",
): String {
    val trimmedStyle = style.trim()
    val promptText = if (trimmedStyle.isNotEmpty()) "$trimmedStyle: $text" else text
    val part = JsonObject().apply { addProperty("text", promptText) }
    val content = JsonObject().apply { add("parts", JsonArray().apply { add(part) }) }
    val prebuiltVoice = JsonObject().apply { addProperty("voiceName", voiceName.trim()) }
    val voiceConfig = JsonObject().apply { add("prebuiltVoiceConfig", prebuiltVoice) }
    val speechConfig = JsonObject().apply { add("voiceConfig", voiceConfig) }
    val generationConfig =
        JsonObject().apply {
            add("responseModalities", JsonArray().apply { add("AUDIO") })
            add("speechConfig", speechConfig)
        }
    return JsonObject().apply {
        add("contents", JsonArray().apply { add(content) })
        add("generationConfig", generationConfig)
    }.toString()
}

internal fun extractGeminiAudioBytes(responseJson: String): Pair<ByteArray, String> {
    val root =
        runCatching { JsonParser.parseString(responseJson) }
            .getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: error("Gemini returned invalid JSON")
    val decoder = Base64.getMimeDecoder()

    // 1. Interactions API: steps[].content[] where type == "audio"
    root.optArray("steps")?.let { steps ->
        for (i in steps.size() - 1 downTo 0) {
            val step = steps[i].takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val contentArray = step.optArray("content") ?: continue
            for (j in contentArray.size() - 1 downTo 0) {
                val item = contentArray[j].takeIf { it.isJsonObject }?.asJsonObject ?: continue
                if (item.optString("type").equals("audio", ignoreCase = true)) {
                    val data = item.optString("data")?.trim().orEmpty()
                    if (data.isNotEmpty()) {
                        val mime = item.optString("mime_type")
                            ?: item.optString("mimeType")
                            ?: "audio/wav"
                        return decoder.decode(data) to mime
                    }
                }
            }
        }
    }

    // 2. Alternate Interactions shape: outputs[] where type == "audio"
    root.optArray("outputs")?.let { outputs ->
        for (i in outputs.size() - 1 downTo 0) {
            val item = outputs[i].takeIf { it.isJsonObject }?.asJsonObject ?: continue
            if (item.optString("type").equals("audio", ignoreCase = true)) {
                val data = item.optString("data")?.trim().orEmpty()
                if (data.isNotEmpty()) {
                    val mime = item.optString("mime_type")
                        ?: item.optString("mimeType")
                        ?: "audio/wav"
                    return decoder.decode(data) to mime
                }
            }
        }
    }

    // 3. generateContent API: candidates[0].content.parts[].inlineData
    root.optArray("candidates")?.firstOrNull()
        ?.takeIf { it.isJsonObject }?.asJsonObject
        ?.optObject("content")
        ?.optArray("parts")
        ?.let { parts ->
            for (partEl in parts) {
                val part = partEl.takeIf { it.isJsonObject }?.asJsonObject ?: continue
                val inline = part.optObject("inlineData") ?: part.optObject("inline_data") ?: continue
                val data = inline.optString("data")?.trim().orEmpty()
                if (data.isNotEmpty()) {
                    val mime = inline.optString("mimeType")
                        ?: inline.optString("mime_type")
                        ?: "audio/L16;rate=24000"
                    return decoder.decode(data) to mime
                }
            }
        }

    error("Gemini returned no audio data")
}

private val pcmSampleRateRegex = Regex("""rate\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)

internal fun ensurePlayableGeminiAudio(bytes: ByteArray, mimeType: String): Pair<ByteArray, String> {
    if (isRiffWav(bytes)) return bytes to "wav"
    val lowerMime = mimeType.lowercase()
    if (lowerMime.contains("mpeg") || lowerMime.contains("mp3")) return bytes to "mp3"
    if (lowerMime.contains("ogg")) return bytes to "ogg"
    if (lowerMime.contains("flac")) return bytes to "flac"
    val sampleRate =
        pcmSampleRateRegex.find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8_000, 96_000)
            ?: 24_000
    return wrapPcm16MonoAsWav(bytes, sampleRate) to "wav"
}

private fun isRiffWav(bytes: ByteArray): Boolean =
    bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() &&
        bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() &&
        bytes[9] == 'A'.code.toByte() &&
        bytes[10] == 'V'.code.toByte() &&
        bytes[11] == 'E'.code.toByte()

internal fun wrapPcm16MonoAsWav(pcmBytes: ByteArray, sampleRate: Int = 24_000): ByteArray {
    val channels = 1
    val bitsPerSample = 16
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val blockAlign = channels * bitsPerSample / 8
    val dataSize = pcmBytes.size
    val totalSize = 36 + dataSize

    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray(Charsets.US_ASCII))
    header.putInt(totalSize)
    header.put("WAVE".toByteArray(Charsets.US_ASCII))
    header.put("fmt ".toByteArray(Charsets.US_ASCII))
    header.putInt(16) // PCM subchunk size
    header.putShort(1.toShort()) // AudioFormat = PCM
    header.putShort(channels.toShort())
    header.putInt(sampleRate)
    header.putInt(byteRate)
    header.putShort(blockAlign.toShort())
    header.putShort(bitsPerSample.toShort())
    header.put("data".toByteArray(Charsets.US_ASCII))
    header.putInt(dataSize)

    val out = ByteArray(44 + dataSize)
    System.arraycopy(header.array(), 0, out, 0, 44)
    System.arraycopy(pcmBytes, 0, out, 44, dataSize)
    return out
}

private fun normalizeElevenLabsBaseUrl(baseUrl: String): String =
    baseUrl.trim().trimEnd('/').ifEmpty { OnlineTtsProvider.ELEVENLABS.defaultEndpoint }
        .removeSuffix("/v1")
        .trimEnd('/')

internal fun resolveElevenLabsTtsUrl(baseUrl: String, voiceId: String): String {
    val encodedVoice = URLEncoder.encode(voiceId.trim(), "UTF-8").replace("+", "%20")
    return "${normalizeElevenLabsBaseUrl(baseUrl)}/v1/text-to-speech/$encodedVoice?output_format=mp3_44100_128"
}

internal fun resolveElevenLabsVoicesUrl(baseUrl: String): String =
    "${normalizeElevenLabsBaseUrl(baseUrl)}/v1/voices"

internal fun buildElevenLabsPayload(model: String, text: String): String =
    JsonObject().apply {
        addProperty("text", text)
        addProperty("model_id", model.trim())
    }.toString()

internal fun parseElevenLabsVoicesJson(json: String): List<AzureVoiceInfo> {
    if (json.isBlank()) return emptyList()
    val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return emptyList()
    if (!root.isJsonObject) return emptyList()
    val voicesArray = root.asJsonObject.optArray("voices") ?: return emptyList()
    return voicesArray
        .mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val voiceId = obj.optString("voice_id")?.trim().orEmpty()
            if (voiceId.isEmpty()) return@mapNotNull null
            val name = obj.optString("name")?.trim().orEmpty().ifEmpty { voiceId }
            val labels = obj.optObject("labels")
            val language = labels?.optString("language")?.trim().orEmpty().ifEmpty { "multilingual" }
            val gender = labels?.optString("gender")?.trim().orEmpty()
                .ifEmpty { obj.optString("category")?.trim().orEmpty() }
                .ifEmpty { "Voice" }
            AzureVoiceInfo(
                shortName = voiceId,
                localName = name,
                displayName = name,
                locale = language,
                gender = gender,
            )
        }
        .distinctBy { it.shortName }
}

internal fun parseGeminiVoicesJson(json: String): List<AzureVoiceInfo> {
    if (json.isBlank()) return emptyList()
    val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return emptyList()
    val voicesArray =
        when {
            root.isJsonObject -> root.asJsonObject.optArray("voices")
            root.isJsonArray -> root.asJsonArray
            else -> null
        } ?: return emptyList()
    return voicesArray
        .mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val obj = element.asJsonObject
            val id =
                obj.optString("id")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: obj.optString("name")?.trim()?.substringAfterLast('/')?.takeIf { it.isNotEmpty() }
                    ?: ""
            if (id.isEmpty()) return@mapNotNull null
            val displayName =
                obj.optString("displayName")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: obj.optString("display_name")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: id
            val description =
                obj.optString("description")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: obj.optString("type")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "Prebuilt"
            val locale =
                obj.optString("languageCode")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: obj.optString("language_code")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: obj.optString("locale")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: "multilingual"
            AzureVoiceInfo(
                shortName = id,
                localName = displayName,
                displayName = displayName,
                locale = locale,
                gender = description.take(24),
            )
        }
        .distinctBy { it.shortName }
}

private val TTS_MODEL_KEYWORDS =
    listOf("tts", "speech", "cosyvoice", "indextts", "kokoro", "voice", "audio", "moss-ttsd")

internal fun sortTtsCandidateModels(models: List<String>): List<String> =
    models
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .sortedWith(
            compareByDescending<String> { model ->
                val lower = model.lowercase()
                TTS_MODEL_KEYWORDS.any { keyword -> lower.contains(keyword) }
            }.thenBy { it.lowercase() }
        )

internal fun detectAudioFileExtension(bytes: ByteArray, contentType: String?): String {
    if (isRiffWav(bytes)) return "wav"
    if (
        bytes.size >= 4 &&
            bytes[0] == 'O'.code.toByte() &&
            bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
    ) {
        return "ogg"
    }
    if (
        bytes.size >= 4 &&
            bytes[0] == 'f'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() &&
            bytes[3] == 'C'.code.toByte()
    ) {
        return "flac"
    }
    val lowerType = contentType?.lowercase().orEmpty()
    return when {
        lowerType.contains("wav") -> "wav"
        lowerType.contains("ogg") -> "ogg"
        lowerType.contains("flac") -> "flac"
        else -> "mp3"
    }
}

internal fun resolveXiaomiMiMoTtsUrl(baseUrl: String): String {
    val trimmed = baseUrl.trim().trimEnd('/').ifEmpty { OnlineTtsProvider.XIAOMI_MIMO.defaultEndpoint }
    return when {
        trimmed.endsWith("/chat/completions", ignoreCase = true) -> trimmed
        trimmed.endsWith("/v1", ignoreCase = true) -> "$trimmed/chat/completions"
        else -> "$trimmed/v1/chat/completions"
    }
}

internal fun buildXiaomiMiMoTtsPayload(
    model: String,
    voice: String,
    text: String,
    style: String = "",
): String {
    val messages = JsonArray()
    val trimmedStyle = style.trim()
    if (trimmedStyle.isNotEmpty()) {
        messages.add(
            JsonObject().apply {
                addProperty("role", "user")
                addProperty("content", trimmedStyle)
            }
        )
    }
    messages.add(
        JsonObject().apply {
            addProperty("role", "assistant")
            addProperty("content", text)
        }
    )
    val audio =
        JsonObject().apply {
            addProperty("format", "mp3")
            addProperty("voice", voice.trim())
        }
    return JsonObject().apply {
        addProperty("model", model.trim())
        add("messages", messages)
        add("audio", audio)
        addProperty("stream", false)
    }.toString()
}

internal fun extractXiaomiMiMoAudioBytes(responseJson: String): ByteArray {
    val root =
        runCatching { JsonParser.parseString(responseJson) }
            .getOrNull()
            ?.takeIf { it.isJsonObject }
            ?.asJsonObject
            ?: error("Xiaomi MiMo returned invalid JSON")
    val errorObj = root.optObject("error")
    if (errorObj != null) {
        val msg = errorObj.optString("message")?.trim().orEmpty()
        error("Xiaomi MiMo error: ${msg.ifBlank { errorObj.toString() }}")
    }
    val data =
        root.optArray("choices")
            ?.firstOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?.optObject("message")
            ?.optObject("audio")
            ?.optString("data")
            ?.trim()
            .orEmpty()
    if (data.isEmpty()) error("Xiaomi MiMo returned no audio data")
    return Base64.getMimeDecoder().decode(data)
}

internal fun buildUsageRegionTag(provider: OnlineTtsProvider, effectiveEndpoint: String): String =
    when (provider) {
        OnlineTtsProvider.AZURE -> effectiveEndpoint.trim().ifBlank { "azure" }
        OnlineTtsProvider.OPENAI_COMPATIBLE -> {
            val host =
                runCatching { URI(effectiveEndpoint.trim()).host }
                    .getOrNull()
                    ?.lowercase()
                    ?.takeIf { it.isNotBlank() }
                    ?: "custom"
            "openai:$host"
        }
        OnlineTtsProvider.MINIMAX -> "minimax"
        OnlineTtsProvider.GEMINI -> "gemini"
        OnlineTtsProvider.ELEVENLABS -> "elevenlabs"
        OnlineTtsProvider.XIAOMI_MIMO -> "xiaomi_mimo"
    }
