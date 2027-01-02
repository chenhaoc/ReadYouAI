package me.ash.reader.domain.service

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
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
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

enum class AiBalanceProviderType {
    DEEPSEEK,
    SILICONFLOW,
    OPENROUTER,
    OPENAI_COMPATIBLE_RELAY,
    UNSUPPORTED,
}

sealed interface AiBalanceQueryResult {
    data class Available(
        val providerLabel: String,
        val primaryBalanceText: String,
        val detailText: String? = null,
    ) : AiBalanceQueryResult

    data class Unsupported(
        val providerLabel: String,
    ) : AiBalanceQueryResult

    data class Failed(
        val providerLabel: String,
        val reason: String,
    ) : AiBalanceQueryResult
}

@Singleton
class AiBalanceQueryService
@Inject
constructor(
    @IODispatcher private val ioDispatcher: CoroutineDispatcher,
) {
    private val httpClient: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()

    suspend fun queryBalance(
        baseUrl: String,
        apiKey: String,
    ): AiBalanceQueryResult =
        withContext(ioDispatcher) {
            val trimmedUrl = baseUrl.trim()
            val trimmedKey = apiKey.trim()
            val provider = detectAiBalanceProvider(trimmedUrl)
            val label = providerDisplayLabel(provider, trimmedUrl)
            if (trimmedUrl.isEmpty() || trimmedKey.isEmpty()) {
                return@withContext AiBalanceQueryResult.Failed(label, "API URL or Key not configured")
            }

            when (provider) {
                AiBalanceProviderType.DEEPSEEK -> queryDeepSeekBalance(trimmedKey, label)
                AiBalanceProviderType.SILICONFLOW -> querySiliconFlowBalance(trimmedUrl, trimmedKey, label)
                AiBalanceProviderType.OPENROUTER -> queryOpenRouterBalance(trimmedKey, label)
                AiBalanceProviderType.OPENAI_COMPATIBLE_RELAY ->
                    queryRelayBalance(trimmedUrl, trimmedKey, label)
                AiBalanceProviderType.UNSUPPORTED -> AiBalanceQueryResult.Unsupported(label)
            }
        }

    private suspend fun queryDeepSeekBalance(apiKey: String, label: String): AiBalanceQueryResult =
        runCatching {
            val req =
                Request.Builder()
                    .url("https://api.deepseek.com/user/balance")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            httpClient.awaitExecute(req).use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@runCatching AiBalanceQueryResult.Failed(label, "HTTP ${resp.code}")
                }
                parseDeepSeekBalanceJson(body, label)
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            AiBalanceQueryResult.Failed(label, error.message ?: "Network error")
        }

    private suspend fun querySiliconFlowBalance(
        baseUrl: String,
        apiKey: String,
        label: String,
    ): AiBalanceQueryResult =
        runCatching {
            val origin = extractOrigin(baseUrl, requireHttps = true) ?: "https://api.siliconflow.cn"
            val host = origin.toHttpUrlOrNull()?.host.orEmpty()
            val req =
                Request.Builder()
                    .url("$origin/v1/user/info")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            httpClient.awaitExecute(req).use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@runCatching AiBalanceQueryResult.Failed(label, "HTTP ${resp.code}")
                }
                parseSiliconFlowBalanceJson(body, label, isCn = matchesDomain(host, "siliconflow.cn"))
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            AiBalanceQueryResult.Failed(label, error.message ?: "Network error")
        }

    private suspend fun queryOpenRouterBalance(apiKey: String, label: String): AiBalanceQueryResult =
        runCatching {
            val req =
                Request.Builder()
                    .url("https://openrouter.ai/api/v1/credits")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            httpClient.awaitExecute(req).use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@runCatching AiBalanceQueryResult.Failed(label, "HTTP ${resp.code}")
                }
                parseOpenRouterCreditsJson(body, label)
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            AiBalanceQueryResult.Failed(label, error.message ?: "Network error")
        }

    private suspend fun queryRelayBalance(
        baseUrl: String,
        apiKey: String,
        label: String,
    ): AiBalanceQueryResult =
        runCatching {
            val base = normalizeApiV1Base(baseUrl)
                ?: return@runCatching AiBalanceQueryResult.Failed(label, "Invalid API URL")
            val subReq =
                Request.Builder()
                    .url("$base/dashboard/billing/subscription")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            val subBody =
                httpClient.awaitExecute(subReq).use { resp ->
                    if (!resp.isSuccessful) {
                        return@runCatching if (resp.code in setOf(404, 405, 501)) {
                            AiBalanceQueryResult.Unsupported(label)
                        } else {
                            AiBalanceQueryResult.Failed(label, "HTTP ${resp.code}")
                        }
                    }
                    resp.body?.string().orEmpty()
                }
            val subJson =
                runCatching { JsonParser.parseString(subBody) }
                    .getOrNull()
                    ?.takeIf { it.isJsonObject }
                    ?.asJsonObject
                    ?: return@runCatching AiBalanceQueryResult.Unsupported(label)
            val hardLimit = subJson.getDoubleOrNull("hard_limit_usd")
                ?: return@runCatching AiBalanceQueryResult.Unsupported(label)

            val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            val end = Date()
            val startCal =
                Calendar.getInstance().apply {
                    time = end
                    add(Calendar.DAY_OF_YEAR, -99)
                }
            val usageUrl =
                "$base/dashboard/billing/usage?start_date=${dateFmt.format(startCal.time)}&end_date=${dateFmt.format(end)}"
            val usageReq =
                Request.Builder()
                    .url(usageUrl)
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            val usedUsd =
                httpClient.awaitExecute(usageReq).use { resp ->
                    if (!resp.isSuccessful) null
                    else {
                        val uBody = resp.body?.string().orEmpty()
                        runCatching {
                            JsonParser.parseString(uBody)
                                .takeIf { it.isJsonObject }
                                ?.asJsonObject
                                ?.getDoubleOrNull("total_usage")
                                ?.div(100.0)
                        }.getOrNull()
                    }
                }
            if (usedUsd != null) {
                val remaining = (hardLimit - usedUsd).coerceAtLeast(0.0)
                AiBalanceQueryResult.Available(
                    providerLabel = label,
                    primaryBalanceText = String.format(Locale.US, "$%.2f", remaining),
                    detailText =
                        String.format(
                            Locale.US,
                            "Total $%.2f · Used $%.2f",
                            hardLimit,
                            usedUsd,
                        ),
                )
            } else {
                AiBalanceQueryResult.Available(
                    providerLabel = label,
                    primaryBalanceText = String.format(Locale.US, "$%.2f", hardLimit),
                    detailText = "Quota limit",
                )
            }
        }.getOrElse { error ->
            if (error is CancellationException) throw error
            AiBalanceQueryResult.Failed(label, error.message ?: "Network error")
        }
}

private fun matchesDomain(host: String, domain: String): Boolean =
    host.equals(domain, ignoreCase = true) || host.endsWith(".$domain", ignoreCase = true)

internal fun detectAiBalanceProvider(baseUrl: String): AiBalanceProviderType {
    val host = extractHost(baseUrl)?.lowercase(Locale.US) ?: return AiBalanceProviderType.UNSUPPORTED
    return when {
        matchesDomain(host, "deepseek.com") -> AiBalanceProviderType.DEEPSEEK
        matchesDomain(host, "siliconflow.cn") || matchesDomain(host, "siliconflow.com") ->
            AiBalanceProviderType.SILICONFLOW
        matchesDomain(host, "openrouter.ai") -> AiBalanceProviderType.OPENROUTER
        matchesDomain(host, "openai.com") ||
            matchesDomain(host, "dashscope.aliyuncs.com") ||
            matchesDomain(host, "volces.com") ||
            matchesDomain(host, "googleapis.com") ||
            matchesDomain(host, "anthropic.com") ||
            matchesDomain(host, "bigmodel.cn") ||
            matchesDomain(host, "moonshot.cn") ||
            matchesDomain(host, "minimaxi.com") ||
            matchesDomain(host, "minimax.chat") ||
            matchesDomain(host, "baichuan-ai.com") ||
            matchesDomain(host, "lingyiwanwu.com") ||
            matchesDomain(host, "x.ai") ||
            matchesDomain(host, "groq.com") ||
            matchesDomain(host, "mistral.ai") -> AiBalanceProviderType.UNSUPPORTED
        else -> AiBalanceProviderType.OPENAI_COMPATIBLE_RELAY
    }
}

internal fun isKnownAutoBalanceProvider(type: AiBalanceProviderType): Boolean =
    type == AiBalanceProviderType.DEEPSEEK ||
        type == AiBalanceProviderType.SILICONFLOW ||
        type == AiBalanceProviderType.OPENROUTER

private fun providerDisplayLabel(type: AiBalanceProviderType, baseUrl: String): String =
    when (type) {
        AiBalanceProviderType.DEEPSEEK -> "DeepSeek"
        AiBalanceProviderType.SILICONFLOW -> "SiliconFlow"
        AiBalanceProviderType.OPENROUTER -> "OpenRouter"
        AiBalanceProviderType.OPENAI_COMPATIBLE_RELAY,
        AiBalanceProviderType.UNSUPPORTED -> extractHost(baseUrl) ?: "Custom API"
    }

internal fun parseDeepSeekBalanceJson(json: String, label: String): AiBalanceQueryResult {
    return runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val infos = obj.get("balance_infos")?.takeIf { it.isJsonArray }?.asJsonArray
        if (infos == null || infos.size() == 0) {
            return AiBalanceQueryResult.Failed(label, "No balance info")
        }
        val first = infos[0].asJsonObject
        val currency = first.getStringOrNull("currency") ?: "CNY"
        val symbol = if (currency.equals("USD", ignoreCase = true)) "$" else "¥"
        val total = first.getStringOrNull("total_balance") ?: "0"
        val granted = first.getStringOrNull("granted_balance")
        val toppedUp = first.getStringOrNull("topped_up_balance")
        val detail =
            buildList {
                if (!toppedUp.isNullOrBlank()) add("Top-up $symbol$toppedUp")
                if (!granted.isNullOrBlank() && granted != "0.00" && granted != "0") {
                    add("Granted $symbol$granted")
                }
            }.joinToString(" · ").takeIf { it.isNotBlank() }
        AiBalanceQueryResult.Available(
            providerLabel = label,
            primaryBalanceText = "$symbol$total",
            detailText = detail,
        )
    }.getOrElse { AiBalanceQueryResult.Failed(label, "Parse error") }
}

internal fun parseSiliconFlowBalanceJson(
    json: String,
    label: String,
    isCn: Boolean,
): AiBalanceQueryResult {
    return runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val data = obj.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: obj
        val symbol = if (isCn) "¥" else "$"
        val total = data.getStringOrNull("totalBalance") ?: data.getStringOrNull("balance") ?: "0"
        val charge = data.getStringOrNull("chargeBalance")
        val gift = data.getStringOrNull("balance")
        val detail =
            buildList {
                if (!charge.isNullOrBlank()) add("Charge $symbol$charge")
                if (!gift.isNullOrBlank() && gift != total) add("Gift $symbol$gift")
            }.joinToString(" · ").takeIf { it.isNotBlank() }
        AiBalanceQueryResult.Available(
            providerLabel = label,
            primaryBalanceText = "$symbol$total",
            detailText = detail,
        )
    }.getOrElse { AiBalanceQueryResult.Failed(label, "Parse error") }
}

internal fun parseOpenRouterCreditsJson(json: String, label: String): AiBalanceQueryResult {
    return runCatching {
        val obj = JsonParser.parseString(json).asJsonObject
        val data = obj.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: obj
        val totalCredits = data.getDoubleOrNull("total_credits") ?: 0.0
        val totalUsage = data.getDoubleOrNull("total_usage") ?: 0.0
        val remaining = (totalCredits - totalUsage).coerceAtLeast(0.0)
        AiBalanceQueryResult.Available(
            providerLabel = label,
            primaryBalanceText = String.format(Locale.US, "$%.2f", remaining),
            detailText =
                String.format(
                    Locale.US,
                    "Credits $%.2f · Used $%.2f",
                    totalCredits,
                    totalUsage,
                ),
        )
    }.getOrElse { AiBalanceQueryResult.Failed(label, "Parse error") }
}

private fun JsonObject.getStringOrNull(key: String): String? =
    runCatching {
        val el = get(key) ?: return@runCatching null
        if (el.isJsonNull || !el.isJsonPrimitive) null else el.asString
    }.getOrNull()

private fun JsonObject.getDoubleOrNull(key: String): Double? =
    runCatching {
        val el = get(key) ?: return@runCatching null
        if (el.isJsonNull || !el.isJsonPrimitive) null else el.asDouble
    }.getOrNull()

private fun extractHost(url: String): String? =
    url.trim().toHttpUrlOrNull()?.host?.takeIf { it.isNotBlank() }

private fun extractOrigin(url: String, requireHttps: Boolean = false): String? {
    val parsed = url.trim().toHttpUrlOrNull() ?: return null
    val scheme = parsed.scheme.lowercase(Locale.US)
    if (requireHttps && scheme != "https") return null
    if (scheme != "http" && scheme != "https") return null
    val defaultPort = if (scheme == "https") 443 else 80
    val portPart = if (parsed.port != defaultPort) ":${parsed.port}" else ""
    return "$scheme://${parsed.host}$portPart"
}

private fun normalizeApiV1Base(baseUrl: String): String? {
    val parsed = baseUrl.trim().toHttpUrlOrNull() ?: return null
    val scheme = parsed.scheme.lowercase(Locale.US)
    if (scheme != "http" && scheme != "https") return null
    val origin = extractOrigin(baseUrl) ?: return null
    val pathSegments = parsed.pathSegments.filter { it.isNotBlank() }
    val normalizedPath =
        when {
            pathSegments.isEmpty() -> "/v1"
            pathSegments.last().equals("v1", ignoreCase = true) -> "/" + pathSegments.joinToString("/")
            else -> "/" + pathSegments.joinToString("/") + "/v1"
        }
    return "$origin$normalizedPath"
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
