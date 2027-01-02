package me.ash.reader.infrastructure.android

import android.content.Context
import com.google.gson.JsonParser
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import me.ash.reader.infrastructure.di.IODispatcher
import me.ash.reader.infrastructure.preference.AiConfigPreset
import me.ash.reader.infrastructure.preference.AzureTtsConfig
import me.ash.reader.infrastructure.preference.OnlineTtsProvider
import me.ash.reader.infrastructure.preference.extractAzureSpeechRegion
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import timber.log.Timber

data class AzureVoiceInfo(
    val shortName: String,
    val localName: String,
    val displayName: String,
    val locale: String,
    val gender: String,
    val styleCount: Int = 0,
) {
    val label: String
        get() =
            if (localName.isNotBlank() && localName != displayName) {
                "$localName ($shortName)"
            } else {
                "$displayName ($shortName)"
            }
}

val BUILTIN_AZURE_VOICES: List<AzureVoiceInfo> =
    listOf(
        AzureVoiceInfo("zh-CN-XiaoxiaoNeural", "晓晓", "Xiaoxiao", "zh-CN", "Female", 12),
        AzureVoiceInfo("zh-CN-YunxiNeural", "云希", "Yunxi", "zh-CN", "Male", 10),
        AzureVoiceInfo("zh-CN-YunyangNeural", "云扬", "Yunyang", "zh-CN", "Male", 3),
        AzureVoiceInfo("zh-CN-XiaoyiNeural", "晓伊", "Xiaoyi", "zh-CN", "Female", 8),
        AzureVoiceInfo("zh-CN-XiaochenNeural", "晓辰", "Xiaochen", "zh-CN", "Female", 0),
        AzureVoiceInfo(
            "zh-CN-XiaoxiaoMultilingualNeural",
            "晓晓 多语种",
            "Xiaoxiao Multilingual",
            "zh-CN",
            "Female",
            0,
        ),
        AzureVoiceInfo(
            "zh-CN-YunyiMultilingualNeural",
            "云逸 多语种",
            "Yunyi Multilingual",
            "zh-CN",
            "Male",
            0,
        ),
        AzureVoiceInfo("zh-CN-YunjianNeural", "云健", "Yunjian", "zh-CN", "Male", 6),
        AzureVoiceInfo("zh-CN-XiaohanNeural", "晓涵", "Xiaohan", "zh-CN", "Female", 8),
        AzureVoiceInfo("zh-CN-XiaomoNeural", "晓墨", "Xiaomo", "zh-CN", "Female", 8),
    )

@Singleton
class AzureTtsService
@Inject
constructor(
    @ApplicationContext private val context: Context,
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
    private val usageStatsStore: AiUsageStatsStore,
) {
    // Dedicated clean OkHttpClient (like OpenAiApiService) without custom trust-all SSL,
    // RSS UserAgent network interceptor, or shared RSS HTTP cache lock.
    private val synthesisHttpClient: OkHttpClient =
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    private val voiceListHttpClient: OkHttpClient =
        OkHttpClient.Builder()
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    val cacheDir: File
        get() = context.cacheDir.resolve(AZURE_TTS_CACHE_DIR_NAME)

    fun loadCachedVoices(endpointOrRegion: String): List<AzureVoiceInfo> {
        val region = extractAzureSpeechRegion(endpointOrRegion) ?: return emptyList()
        val file = voiceListCacheFile(region)
        if (!file.isFile) return emptyList()
        return runCatching { parseAzureVoicesJson(file.readText()) }.getOrDefault(emptyList())
    }

    fun loadVoicesForProvider(config: AzureTtsConfig): List<AzureVoiceInfo> {
        val provider = config.provider
        if (provider == OnlineTtsProvider.AZURE) {
            return loadCachedVoices(config.endpointOrRegion).ifEmpty { BUILTIN_AZURE_VOICES }
        }
        val cachedFile = providerVoiceListCacheFile(provider)
        if (cachedFile.isFile) {
            val raw = runCatching { cachedFile.readText() }.getOrNull().orEmpty()
            val parsed =
                runCatching {
                    when (provider) {
                        OnlineTtsProvider.ELEVENLABS -> parseElevenLabsVoicesJson(raw)
                        OnlineTtsProvider.GEMINI -> parseGeminiVoicesJson(raw)
                        else -> emptyList()
                    }
                }.getOrDefault(emptyList())
            if (parsed.isNotEmpty()) return parsed
        }
        return builtinVoicesFor(provider)
    }

    suspend fun fetchVoicesForProvider(
        config: AzureTtsConfig,
        aiPresets: List<AiConfigPreset>,
    ): Result<List<AzureVoiceInfo>> =
        when (config.provider) {
            OnlineTtsProvider.AZURE ->
                fetchVoices(
                    endpointOrRegion = config.endpointOrRegion,
                    apiKey = config.apiKey,
                )
            OnlineTtsProvider.ELEVENLABS ->
                fetchElevenLabsVoices(
                    baseUrl = config.resolveEffectiveEndpoint(aiPresets),
                    apiKey = config.resolveEffectiveApiKey(aiPresets),
                )
            OnlineTtsProvider.GEMINI ->
                fetchGeminiVoices(
                    baseUrl = config.resolveEffectiveEndpoint(aiPresets),
                    apiKey = config.resolveEffectiveApiKey(aiPresets),
                )
            OnlineTtsProvider.OPENAI_COMPATIBLE,
            OnlineTtsProvider.MINIMAX,
            OnlineTtsProvider.XIAOMI_MIMO -> Result.success(builtinVoicesFor(config.provider))
        }

    private suspend fun fetchElevenLabsVoices(
        baseUrl: String,
        apiKey: String,
    ): Result<List<AzureVoiceInfo>> =
        withContext(ioDispatcher) {
            runCatching {
                val key = apiKey.trim()
                if (key.isEmpty()) error("ElevenLabs API key is required")
                val request =
                    Request.Builder()
                        .url(resolveElevenLabsVoicesUrl(baseUrl))
                        .header("xi-api-key", key)
                        .header("Accept-Encoding", "identity")
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()
                voiceListHttpClient.awaitExecute(request).use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        error("HTTP ${response.code}: ${bodyStr.take(160).ifBlank { response.message }}")
                    }
                    val parsed = parseElevenLabsVoicesJson(bodyStr)
                    if (parsed.isNotEmpty()) {
                        runCatching {
                            val target = providerVoiceListCacheFile(OnlineTtsProvider.ELEVENLABS)
                            writeTextAtomically(target, bodyStr)
                        }
                    }
                    parsed.ifEmpty { BUILTIN_ELEVENLABS_VOICES }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Timber.tag(TAG).w(error, "ElevenLabs fetchVoices failed")
            }
        }

    private suspend fun fetchGeminiVoices(
        baseUrl: String,
        apiKey: String,
    ): Result<List<AzureVoiceInfo>> =
        withContext(ioDispatcher) {
            runCatching {
                val key = apiKey.trim()
                if (key.isEmpty()) error("Gemini API key is required")
                val request =
                    Request.Builder()
                        .url(resolveGeminiVoicesUrl(baseUrl))
                        .header("x-goog-api-key", key)
                        .header("Accept-Encoding", "identity")
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()
                voiceListHttpClient.awaitExecute(request).use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        if (response.code in setOf(404, 405, 501)) {
                            // Fall back cleanly to built-in prebuilt voices on proxies/endpoints that lack /v1beta/voices
                            return@runCatching BUILTIN_GEMINI_VOICES
                        }
                        error("HTTP ${response.code}: ${bodyStr.take(160).ifBlank { response.message }}")
                    }
                    val parsed = parseGeminiVoicesJson(bodyStr)
                    if (parsed.isNotEmpty()) {
                        runCatching {
                            val target = providerVoiceListCacheFile(OnlineTtsProvider.GEMINI)
                            writeTextAtomically(target, bodyStr)
                        }
                    }
                    parsed.ifEmpty { BUILTIN_GEMINI_VOICES }
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Timber.tag(TAG).w(error, "Gemini fetchVoices failed")
            }
        }

    suspend fun fetchVoices(
        endpointOrRegion: String,
        apiKey: String,
    ): Result<List<AzureVoiceInfo>> =
        withContext(ioDispatcher) {
            runCatching {
                val region =
                    extractAzureSpeechRegion(endpointOrRegion)
                        ?: error("Invalid Azure region or endpoint")
                val key = apiKey.trim()
                if (key.isEmpty()) error("Azure API key is required")

                val request =
                    Request.Builder()
                        .url("https://$region.tts.speech.microsoft.com/cognitiveservices/voices/list")
                        .header("Ocp-Apim-Subscription-Key", key)
                        .header("Accept-Encoding", "identity")
                        .header("User-Agent", USER_AGENT)
                        .get()
                        .build()

                voiceListHttpClient.awaitExecute(request).use { response ->
                    val bodyStr = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        error("HTTP ${response.code}: ${bodyStr.take(160).ifBlank { response.message }}")
                    }
                    val parsed = parseAzureVoicesJson(bodyStr)
                    if (parsed.isNotEmpty()) {
                        runCatching {
                            val target = voiceListCacheFile(region)
                            target.parentFile?.mkdirs()
                            val tmp = File.createTempFile("voices_$region.", ".tmp", target.parentFile)
                            try {
                                tmp.writeText(bodyStr)
                                if (!tmp.renameTo(target)) {
                                    target.writeText(bodyStr)
                                }
                            } finally {
                                if (tmp.exists()) tmp.delete()
                            }
                        }
                    }
                    parsed
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Timber.tag(TAG).w(error, "Azure TTS fetchVoices failed")
            }
        }

    suspend fun synthesizeToFile(
        endpointOrRegion: String,
        apiKey: String,
        voiceName: String,
        text: String,
    ): Result<File> =
        withContext(ioDispatcher) {
            runCatching {
                val region =
                    extractAzureSpeechRegion(endpointOrRegion)
                        ?: error("Invalid Azure region or endpoint")
                val key = apiKey.trim()
                if (key.isEmpty()) error("Azure API key is required")
                val voice = voiceName.trim().ifEmpty { error("Azure voice name is required") }
                val normalizedText = text.trim()
                if (normalizedText.isEmpty()) error("Empty text for TTS synthesis")

                val targetDir = cacheDir.apply { mkdirs() }
                val cacheFile = File(targetDir, "${sha256Hex("$region|$voice|$normalizedText")}.mp3")
                if (cacheFile.isFile && cacheFile.length() > 128L) {
                    cacheFile.setLastModified(System.currentTimeMillis())
                    usageStatsStore.recordTtsCacheHit(
                        region = region,
                        voiceName = voice,
                        charCount = normalizedText.length,
                        model = "Azure Neural",
                    )
                    return@runCatching cacheFile
                }

                val ssml = buildAzureSsml(voiceName = voice, text = normalizedText)
                val request =
                    Request.Builder()
                        .url("https://$region.tts.speech.microsoft.com/cognitiveservices/v1")
                        .header("Ocp-Apim-Subscription-Key", key)
                        .header("Content-Type", "application/ssml+xml")
                        .header("X-Microsoft-OutputFormat", OUTPUT_FORMAT)
                        .header("Accept-Encoding", "identity")
                        .header("User-Agent", USER_AGENT)
                        .post(ssml.toRequestBody(SSML_MEDIA_TYPE))
                        .build()

                synthesisHttpClient.awaitExecute(request).use { response ->
                    if (!response.isSuccessful) {
                        val err = response.body?.string()?.take(160).orEmpty()
                        error("HTTP ${response.code}: ${err.ifBlank { response.message }}")
                    }
                    val bytes = response.body?.bytes() ?: error("Empty audio response")
                    if (bytes.size < 128) error("Audio response too small (${bytes.size} bytes)")
                    val tmpFile = File.createTempFile("${cacheFile.name}.", ".tmp", targetDir)
                    try {
                        tmpFile.writeBytes(bytes)
                        if (!tmpFile.renameTo(cacheFile)) {
                            if (!cacheFile.isFile || cacheFile.length() <= 128L) {
                                error("Failed to finalize Azure TTS cache file")
                            }
                        }
                    } finally {
                        if (tmpFile.exists()) tmpFile.delete()
                    }
                }

                usageStatsStore.recordTtsSynthesis(
                    region = region,
                    voiceName = voice,
                    charCount = normalizedText.length,
                    model = "Azure Neural",
                )
                pruneCacheIfNeeded(targetDir)
                cacheFile
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Timber.tag(TAG).w(error, "Azure TTS synthesis failed")
            }
        }

    suspend fun synthesizeToFile(
        config: AzureTtsConfig,
        aiPresets: List<AiConfigPreset>,
        voiceName: String,
        text: String,
    ): Result<File> {
        if (config.provider == OnlineTtsProvider.AZURE) {
            return synthesizeToFile(
                endpointOrRegion = config.endpointOrRegion,
                apiKey = config.apiKey,
                voiceName = voiceName,
                text = text,
            )
        }
        return withContext(ioDispatcher) {
            runCatching {
                val provider = config.provider
                val profile = config.profileFor(provider)
                val endpoint = config.resolveEffectiveEndpoint(aiPresets)
                val apiKey = config.resolveEffectiveApiKey(aiPresets)
                val model = profile.model.trim().ifEmpty { provider.defaultModel }
                val voice = voiceName.trim().ifEmpty { provider.defaultVoice }
                val instructions = profile.instructions.trim()
                val normalizedText = text.trim()
                if (normalizedText.isEmpty()) error("Empty text for TTS synthesis")
                if (provider != OnlineTtsProvider.OPENAI_COMPATIBLE && apiKey.isEmpty()) {
                    error("${provider.name} API key is required")
                }

                val targetDir = cacheDir.apply { mkdirs() }
                val cacheKey =
                    sha256Hex("${provider.id}|$endpoint|$model|$voice|$instructions|$normalizedText")
                val usageRegion = buildUsageRegionTag(provider, endpoint)
                val existingCached = findCachedAudioFile(targetDir, cacheKey)
                if (existingCached != null) {
                    existingCached.setLastModified(System.currentTimeMillis())
                    usageStatsStore.recordTtsCacheHit(
                        region = usageRegion,
                        voiceName = voice,
                        charCount = normalizedText.length,
                        model = model,
                    )
                    return@runCatching existingCached
                }

                val (audioBytes, extension) =
                    when (provider) {
                        OnlineTtsProvider.OPENAI_COMPATIBLE ->
                            synthesizeOpenAiCompatible(
                                baseUrl = endpoint,
                                apiKey = apiKey,
                                model = model,
                                voice = voice,
                                text = normalizedText,
                                instructions = instructions,
                            )
                        OnlineTtsProvider.MINIMAX ->
                            synthesizeMiniMax(
                                endpoint = endpoint,
                                apiKey = apiKey,
                                model = model,
                                voiceId = voice,
                                text = normalizedText,
                            )
                        OnlineTtsProvider.GEMINI ->
                            synthesizeGemini(
                                baseUrl = endpoint,
                                apiKey = apiKey,
                                model = model,
                                voiceName = voice,
                                text = normalizedText,
                                style = instructions,
                            )
                        OnlineTtsProvider.ELEVENLABS ->
                            synthesizeElevenLabs(
                                baseUrl = endpoint,
                                apiKey = apiKey,
                                model = model,
                                voiceId = voice,
                                text = normalizedText,
                            )
                        OnlineTtsProvider.XIAOMI_MIMO ->
                            synthesizeXiaomiMiMo(
                                baseUrl = endpoint,
                                apiKey = apiKey,
                                model = model,
                                voice = voice,
                                text = normalizedText,
                                style = instructions,
                            )
                        OnlineTtsProvider.AZURE -> error("Unexpected Azure dispatch")
                    }

                if (audioBytes.size < 128) error("Audio response too small (${audioBytes.size} bytes)")
                val cacheFile = File(targetDir, "$cacheKey.$extension")
                writeFileAtomically(cacheFile, audioBytes)

                usageStatsStore.recordTtsSynthesis(
                    region = usageRegion,
                    voiceName = voice,
                    charCount = normalizedText.length,
                    model = model,
                )
                pruneCacheIfNeeded(targetDir)
                cacheFile
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Timber.tag(TAG).w(error, "Online TTS synthesis failed (%s)", config.provider.id)
            }
        }
    }

    private suspend fun synthesizeOpenAiCompatible(
        baseUrl: String,
        apiKey: String,
        model: String,
        voice: String,
        text: String,
        instructions: String,
    ): Pair<ByteArray, String> {
        val payload = buildOpenAiSpeechPayload(model, voice, text, instructions)
        val requestBuilder =
            Request.Builder()
                .url(resolveOpenAiSpeechUrl(baseUrl))
                .header("Accept-Encoding", "identity")
                .header("User-Agent", USER_AGENT)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
        if (apiKey.isNotBlank()) {
            requestBuilder.header("Authorization", "Bearer $apiKey")
        }
        synthesisHttpClient.awaitExecute(requestBuilder.build()).use { response ->
            if (!response.isSuccessful) {
                val err = response.body?.string()?.take(200).orEmpty()
                error("HTTP ${response.code}: ${err.ifBlank { response.message }}")
            }
            val bytes = response.body?.bytes() ?: error("Empty audio response")
            val contentType = response.header("Content-Type")
            validateBinaryAudioResponse(bytes, contentType)
            val ext = detectAudioFileExtension(bytes, contentType)
            return bytes to ext
        }
    }

    private suspend fun synthesizeMiniMax(
        endpoint: String,
        apiKey: String,
        model: String,
        voiceId: String,
        text: String,
    ): Pair<ByteArray, String> {
        val payload = buildMiniMaxT2aPayload(model, voiceId, text)
        val request =
            Request.Builder()
                .url(resolveMiniMaxT2aUrl(endpoint))
                .header("Authorization", "Bearer $apiKey")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", USER_AGENT)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        synthesisHttpClient.awaitExecute(request).use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("HTTP ${response.code}: ${bodyStr.take(200).ifBlank { response.message }}")
            }
            val bytes = parseMiniMaxT2aAudioHex(bodyStr)
            val ext = detectAudioFileExtension(bytes, "audio/mpeg")
            return bytes to ext
        }
    }

    private suspend fun synthesizeGemini(
        baseUrl: String,
        apiKey: String,
        model: String,
        voiceName: String,
        text: String,
        style: String,
    ): Pair<ByteArray, String> {
        val payload =
            if (isGeminiInteractionsModel(model)) {
                buildGeminiInteractionsPayload(model, voiceName, text, style)
            } else {
                buildGeminiGenerateContentPayload(voiceName, text, style)
            }
        val request =
            Request.Builder()
                .url(resolveGeminiTtsUrl(baseUrl, model))
                .header("x-goog-api-key", apiKey)
                .header("Accept-Encoding", "identity")
                .header("User-Agent", USER_AGENT)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        synthesisHttpClient.awaitExecute(request).use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("HTTP ${response.code}: ${bodyStr.take(200).ifBlank { response.message }}")
            }
            val (rawBytes, mimeType) = extractGeminiAudioBytes(bodyStr)
            return ensurePlayableGeminiAudio(rawBytes, mimeType)
        }
    }

    private suspend fun synthesizeElevenLabs(
        baseUrl: String,
        apiKey: String,
        model: String,
        voiceId: String,
        text: String,
    ): Pair<ByteArray, String> {
        val payload = buildElevenLabsPayload(model, text)
        val request =
            Request.Builder()
                .url(resolveElevenLabsTtsUrl(baseUrl, voiceId))
                .header("xi-api-key", apiKey)
                .header("Accept", "audio/mpeg")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", USER_AGENT)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        synthesisHttpClient.awaitExecute(request).use { response ->
            if (!response.isSuccessful) {
                val err = response.body?.string()?.take(200).orEmpty()
                error("HTTP ${response.code}: ${err.ifBlank { response.message }}")
            }
            val bytes = response.body?.bytes() ?: error("Empty audio response")
            val contentType = response.header("Content-Type")
            validateBinaryAudioResponse(bytes, contentType)
            val ext = detectAudioFileExtension(bytes, contentType)
            return bytes to ext
        }
    }

    private suspend fun synthesizeXiaomiMiMo(
        baseUrl: String,
        apiKey: String,
        model: String,
        voice: String,
        text: String,
        style: String,
    ): Pair<ByteArray, String> {
        val payload = buildXiaomiMiMoTtsPayload(model, voice, text, style)
        val request =
            Request.Builder()
                .url(resolveXiaomiMiMoTtsUrl(baseUrl))
                .header("Authorization", "Bearer $apiKey")
                .header("Accept-Encoding", "identity")
                .header("User-Agent", USER_AGENT)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
        synthesisHttpClient.awaitExecute(request).use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                error("HTTP ${response.code}: ${bodyStr.take(200).ifBlank { response.message }}")
            }
            val bytes = extractXiaomiMiMoAudioBytes(bodyStr)
            val ext = detectAudioFileExtension(bytes, "audio/mpeg")
            return bytes to ext
        }
    }

    fun clearCache() {
        runCatching { cacheDir.deleteRecursively() }
    }

    private fun voiceListCacheFile(region: String): File =
        cacheDir.resolve("voices_$region.json")

    private fun providerVoiceListCacheFile(provider: OnlineTtsProvider): File =
        cacheDir.resolve("voices_provider_${provider.id}.json")

    private fun findCachedAudioFile(dir: File, cacheKey: String): File? =
        AUDIO_EXTENSIONS.firstNotNullOfOrNull { ext ->
            val candidate = File(dir, "$cacheKey.$ext")
            candidate.takeIf { it.isFile && it.length() > 128L }
        }

    private fun writeFileAtomically(target: File, bytes: ByteArray) {
        target.parentFile?.mkdirs()
        val tmpFile = File.createTempFile("${target.nameWithoutExtension}.", ".tmp", target.parentFile)
        try {
            tmpFile.writeBytes(bytes)
            if (!tmpFile.renameTo(target)) {
                target.writeBytes(bytes)
            }
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    private fun writeTextAtomically(target: File, text: String) {
        target.parentFile?.mkdirs()
        val tmpFile = File.createTempFile("${target.nameWithoutExtension}.", ".tmp", target.parentFile)
        try {
            tmpFile.writeText(text)
            if (!tmpFile.renameTo(target)) {
                target.writeText(text)
            }
        } finally {
            if (tmpFile.exists()) tmpFile.delete()
        }
    }

    private fun pruneCacheIfNeeded(dir: File) {
        runCatching {
            val staleCutoff = System.currentTimeMillis() - 5L * 60L * 1000L
            dir.listFiles { f -> f.isFile && f.name.endsWith(".tmp") && f.lastModified() < staleCutoff }
                ?.forEach { it.delete() }
            val files =
                dir.listFiles { f ->
                    f.isFile && AUDIO_EXTENSIONS.any { ext -> f.name.endsWith(".$ext") }
                } ?: return
            var totalBytes = files.sumOf { it.length() }
            if (files.size <= MAX_CACHE_FILES && totalBytes <= MAX_CACHE_BYTES) return
            val sortedOldest = files.sortedBy { it.lastModified() }
            var remainingCount = files.size
            for (file in sortedOldest) {
                if (remainingCount <= MAX_CACHE_FILES * 3 / 4 && totalBytes <= MAX_CACHE_BYTES * 3 / 4) {
                    break
                }
                val len = file.length()
                if (file.delete()) {
                    totalBytes -= len
                    remainingCount--
                }
            }
        }
    }

    companion object {
        private const val TAG = "AzureTtsService"
        private const val USER_AGENT = "ReadYouAI"
        private const val OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
        private val SSML_MEDIA_TYPE = "application/ssml+xml; charset=utf-8".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val AUDIO_EXTENSIONS = listOf("mp3", "wav", "ogg", "flac")
        const val AZURE_TTS_CACHE_DIR_NAME = "azure_tts"
        private const val MAX_CACHE_FILES = 300
        private const val MAX_CACHE_BYTES = 60L * 1024L * 1024L
    }
}

private val featuredZhVoicesOrder =
    listOf(
        "zh-CN-XiaoxiaoNeural",
        "zh-CN-YunxiNeural",
        "zh-CN-YunyangNeural",
        "zh-CN-XiaoyiNeural",
        "zh-CN-XiaochenNeural",
        "zh-CN-XiaoxiaoMultilingualNeural",
        "zh-CN-YunyiMultilingualNeural",
        "zh-CN-YunjianNeural",
    )

internal fun parseAzureVoicesJson(json: String): List<AzureVoiceInfo> {
    if (json.isBlank()) return emptyList()
    val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return emptyList()
    if (!root.isJsonArray) return emptyList()
    val parsed =
        root.asJsonArray
            .mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                val obj = element.asJsonObject
                val shortName =
                    obj.get("ShortName")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                if (shortName.isEmpty()) return@mapNotNull null
                val localName =
                    obj.get("LocalName")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                        .ifEmpty { shortName }
                val displayName =
                    obj.get("DisplayName")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                        .ifEmpty { localName }
                val locale =
                    obj.get("Locale")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                val gender =
                    obj.get("Gender")?.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
                val styles =
                    obj.get("StyleList")?.takeIf { it.isJsonArray }?.asJsonArray?.size() ?: 0
                AzureVoiceInfo(
                    shortName = shortName,
                    localName = localName,
                    displayName = displayName,
                    locale = locale,
                    gender = gender,
                    styleCount = styles,
                )
            }
            .distinctBy { it.shortName }
    return sortAzureVoices(parsed)
}

internal fun sortAzureVoices(voices: List<AzureVoiceInfo>): List<AzureVoiceInfo> =
    voices.sortedWith(
        compareBy<AzureVoiceInfo> { voice ->
            val featuredIdx = featuredZhVoicesOrder.indexOf(voice.shortName)
            when {
                featuredIdx >= 0 -> featuredIdx
                voice.locale.equals("zh-CN", ignoreCase = true) -> 100
                voice.locale.startsWith("zh-", ignoreCase = true) -> 200
                voice.shortName.contains("Multilingual", ignoreCase = true) -> 300
                voice.locale.startsWith("en-", ignoreCase = true) -> 400
                else -> 500
            }
        }.thenBy { it.locale }.thenBy { it.shortName }
    )

internal fun buildAzureSsml(voiceName: String, text: String): String {
    val locale = escapeXmlForSsml(extractLocaleFromVoiceName(voiceName))
    val escapedText = escapeXmlForSsml(text)
    val escapedVoice = escapeXmlForSsml(voiceName)
    return "<speak version='1.0' xml:lang='$locale'><voice xml:lang='$locale' name='$escapedVoice'>$escapedText</voice></speak>"
}

private val azureLangCodeRegex = Regex("^[a-zA-Z]{2,3}$")
private val azureRegionCodeRegex = Regex("^[a-zA-Z]{2,4}$")

internal fun extractLocaleFromVoiceName(voiceName: String): String {
    val parts = voiceName.trim().split('-')
    return if (
        parts.size >= 2 &&
            azureLangCodeRegex.matches(parts[0]) &&
            azureRegionCodeRegex.matches(parts[1])
    ) {
        "${parts[0].lowercase()}-${parts[1].uppercase()}"
    } else {
        "zh-CN"
    }
}

internal fun escapeXmlForSsml(text: String): String =
    buildString(text.length + 16) {
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            when {
                ch == '&' -> append("&amp;")
                ch == '<' -> append("&lt;")
                ch == '>' -> append("&gt;")
                ch == '"' -> append("&quot;")
                ch == '\'' -> append("&apos;")
                Character.isHighSurrogate(ch) -> {
                    if (i + 1 < text.length && Character.isLowSurrogate(text[i + 1])) {
                        append(ch)
                        append(text[i + 1])
                        i++
                    }
                }
                Character.isLowSurrogate(ch) -> Unit
                ch == '\t' || ch == '\n' || ch == '\r' ||
                    (ch.code in 0x20..0xD7FF && ch.code != 0x7F) ||
                    ch.code in 0xE000..0xFFFD -> append(ch)
            }
            i++
        }
    }

private suspend fun OkHttpClient.awaitExecute(request: Request): Response =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (continuation.isActive) {
                        continuation.resume(response)
                    } else {
                        response.close()
                    }
                }
            }
        )
    }

private fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}
