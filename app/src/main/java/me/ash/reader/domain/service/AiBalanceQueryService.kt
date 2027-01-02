package me.ash.reader.domain.service

import com.google.gson.JsonParser
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import me.ash.reader.infrastructure.di.IODispatcher
import okhttp3.OkHttpClient
import okhttp3.Request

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

    private fun queryDeepSeekBalance(apiKey: String, label: String): AiBalanceQueryResult =
        runCatching {
            val req =
                Request.Builder()
                    .url("https://api.deepseek.com/user/balance")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@runCatching AiBalanceQueryResult.Failed(label, "HTTP ${resp.code}")
                }
                parseDeepSeekBalanceJson(body, label)
            }
        }.getOrElse { AiBalanceQueryResult.Failed(label, it.message ?: "Network error") }

    private fun querySiliconFlowBalance(
        baseUrl: String,
        apiKey: String,
        label: String,
    ): AiBalanceQueryResult =
        runCatching {
            val origin = extractOrigin(baseUrl) ?: "https://api.siliconflow.cn"
            val req =
                Request.Builder()
                    .url("$origin/v1/user/info")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@runCatching AiBalanceQueryResult.Failed(label, "HTTP ${resp.code}")
                }
                parseSiliconFlowBalanceJson(body, label, isCn = origin.contains(".cn", ignoreCase = true))
            }
        }.getOrElse { AiBalanceQueryResult.Failed(label, it.message ?: "Network error") }

    private fun queryOpenRouterBalance(apiKey: String, label: String): AiBalanceQueryResult =
        runCatching {
            val req =
                Request.Builder()
                    .url("https://openrouter.ai/api/v1/credits")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@runCatching AiBalanceQueryResult.Failed(label, "HTTP ${resp.code}")
                }
                parseOpenRouterCreditsJson(body, label)
            }
        }.getOrElse { AiBalanceQueryResult.Failed(label, it.message ?: "Network error") }

    private fun queryRelayBalance(
        baseUrl: String,
        apiKey: String,
        label: String,
    ): AiBalanceQueryResult =
        runCatching {
            val base = normalizeApiV1Base(baseUrl)
            val subReq =
                Request.Builder()
                    .url("$base/dashboard/billing/subscription")
                    .header("Authorization", "Bearer $apiKey")
                    .header("Accept", "application/json")
                    .get()
                    .build()
            val subBody =
                httpClient.newCall(subReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        return@runCatching AiBalanceQueryResult.Unsupported(label)
                    }
                    resp.body?.string().orEmpty()
                }
            val subJson = JsonParser.parseString(subBody).asJsonObject
            val hardLimit = subJson.get("hard_limit_usd")?.asDouble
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
                httpClient.newCall(usageReq).execute().use { resp ->
                    if (!resp.isSuccessful) null
                    else {
                        val uBody = resp.body?.string().orEmpty()
                        runCatching {
                            JsonParser.parseString(uBody).asJsonObject
                                .get("total_usage")?.asDouble?.div(100.0)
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
        }.getOrElse { AiBalanceQueryResult.Unsupported(label) }
}

internal fun detectAiBalanceProvider(baseUrl: String): AiBalanceProviderType {
    val host = extractHost(baseUrl)?.lowercase(Locale.US) ?: return AiBalanceProviderType.UNSUPPORTED
    return when {
        host.contains("deepseek.com") -> AiBalanceProviderType.DEEPSEEK
        host.contains("siliconflow.cn") || host.contains("siliconflow.com") ->
            AiBalanceProviderType.SILICONFLOW
        host.contains("openrouter.ai") -> AiBalanceProviderType.OPENROUTER
        host == "api.openai.com" ||
            host.contains("dashscope.aliyuncs.com") ||
            host.contains("volces.com") ||
            host.contains("googleapis.com") ||
            host.contains("anthropic.com") ||
            host.contains("bigmodel.cn") ||
            host.contains("moonshot.cn") ||
            host.contains("minimax.") ||
            host.contains("baichuan-ai.com") ||
            host.contains("lingyiwanwu.com") -> AiBalanceProviderType.UNSUPPORTED
        else -> AiBalanceProviderType.OPENAI_COMPATIBLE_RELAY
    }
}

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
        val infos = obj.getAsJsonArray("balance_infos")
        if (infos == null || infos.size() == 0) {
            return AiBalanceQueryResult.Failed(label, "No balance info")
        }
        val first = infos[0].asJsonObject
        val currency = first.get("currency")?.asString ?: "CNY"
        val symbol = if (currency.equals("USD", ignoreCase = true)) "$" else "¥"
        val total = first.get("total_balance")?.asString ?: "0"
        val granted = first.get("granted_balance")?.asString
        val toppedUp = first.get("topped_up_balance")?.asString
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
        val data = obj.getAsJsonObject("data") ?: obj
        val symbol = if (isCn) "¥" else "$"
        val total = data.get("totalBalance")?.asString ?: data.get("balance")?.asString ?: "0"
        val charge = data.get("chargeBalance")?.asString
        val gift = data.get("balance")?.asString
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
        val data = obj.getAsJsonObject("data") ?: obj
        val totalCredits = data.get("total_credits")?.asDouble ?: 0.0
        val totalUsage = data.get("total_usage")?.asDouble ?: 0.0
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

private fun extractHost(url: String): String? =
    runCatching { URI(url.trim()).host }.getOrNull()?.takeIf { it.isNotBlank() }

private fun extractOrigin(url: String): String? =
    runCatching {
        val uri = URI(url.trim())
        val scheme = uri.scheme ?: return null
        val host = uri.host ?: return null
        val portPart = if (uri.port > 0) ":${uri.port}" else ""
        "$scheme://$host$portPart"
    }.getOrNull()

private fun normalizeApiV1Base(baseUrl: String): String {
    val clean = baseUrl.trim().trimEnd('/')
    return if (clean.endsWith("/v1", ignoreCase = true)) clean else "$clean/v1"
}
