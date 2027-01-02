package me.ash.reader.domain.service

import java.text.SimpleDateFormat
import java.util.Locale
import me.ash.reader.infrastructure.android.AZURE_F0_MONTHLY_FREE_CHARS
import me.ash.reader.infrastructure.android.AiUsageFeature
import me.ash.reader.infrastructure.android.AiUsageSnapshot
import me.ash.reader.infrastructure.android.AiUsageTimeRange
import me.ash.reader.infrastructure.android.LlmUsageBucket
import me.ash.reader.infrastructure.android.TtsUsageBucket
import me.ash.reader.infrastructure.android.estimateTokensFromText
import me.ash.reader.infrastructure.android.formatCompactCount
import me.ash.reader.infrastructure.android.naturalWeekBounds
import me.ash.reader.infrastructure.android.summarizeAiUsage
import me.ash.reader.infrastructure.preference.AiConfigPreset
import me.ash.reader.ui.page.settings.ai.buildBalanceQueryTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiUsageAndBalanceTest {

    @Test
    fun `summarizeAiUsage aggregates today month and all time accurately`() {
        val nowMillis = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("2026-05-15 10:00")!!.time
        val snapshot =
            AiUsageSnapshot(
                llmBuckets =
                    listOf(
                        LlmUsageBucket(
                            dateKey = "2026-05-15",
                            feature = AiUsageFeature.SUMMARY,
                            model = "deepseek-chat",
                            requestCount = 3,
                            promptTokens = 1000,
                            completionTokens = 400,
                            estimatedRequestCount = 0,
                        ),
                        LlmUsageBucket(
                            dateKey = "2026-05-03",
                            feature = AiUsageFeature.CHAT,
                            model = "deepseek-reasoner",
                            requestCount = 2,
                            promptTokens = 2000,
                            completionTokens = 800,
                            estimatedRequestCount = 1,
                        ),
                        LlmUsageBucket(
                            dateKey = "2026-04-28",
                            feature = AiUsageFeature.DAILY_BRIEF,
                            model = "deepseek-chat",
                            requestCount = 1,
                            promptTokens = 5000,
                            completionTokens = 1500,
                            estimatedRequestCount = 0,
                        ),
                    ),
                ttsBuckets =
                    listOf(
                        TtsUsageBucket(
                            dateKey = "2026-05-15",
                            region = "eastasia",
                            voiceName = "zh-CN-XiaoxiaoNeural",
                            requestCount = 4,
                            synthesizedChars = 2500,
                            cacheHitCount = 2,
                            cacheSavedChars = 1200,
                        ),
                        TtsUsageBucket(
                            dateKey = "2026-05-01",
                            region = "eastasia",
                            voiceName = "zh-CN-YunxiNeural",
                            requestCount = 6,
                            synthesizedChars = 7500,
                            cacheHitCount = 1,
                            cacheSavedChars = 300,
                        ),
                        TtsUsageBucket(
                            dateKey = "2026-04-20",
                            region = "eastasia",
                            voiceName = "zh-CN-XiaoxiaoNeural",
                            requestCount = 10,
                            synthesizedChars = 20000,
                            cacheHitCount = 5,
                            cacheSavedChars = 4000,
                        ),
                    ),
            )

        val today = summarizeAiUsage(snapshot, AiUsageTimeRange.TODAY, nowMillis)
        assertEquals(3L, today.llmRequestCount)
        assertEquals(1400L, today.llmTotalTokens)
        assertEquals(2500L, today.ttsSynthesizedChars)
        assertEquals(1200L, today.ttsCacheSavedChars)
        // Monthly Azure counter always tracks full current month regardless of selected range
        assertEquals(10_000L, today.azureMonthlyCharsUsed)
        assertEquals(10_000f / AZURE_F0_MONTHLY_FREE_CHARS.toFloat(), today.azureMonthlyQuotaProgress, 0.0001f)

        val month = summarizeAiUsage(snapshot, AiUsageTimeRange.THIS_MONTH, nowMillis)
        assertEquals(5L, month.llmRequestCount)
        assertEquals(4200L, month.llmTotalTokens)
        assertEquals(1L, month.llmEstimatedRequestCount)
        assertEquals(2, month.byFeature.size)
        assertEquals(AiUsageFeature.CHAT, month.byFeature.first().feature)
        assertEquals(10_000L, month.ttsSynthesizedChars)
        assertEquals(1500L, month.ttsCacheSavedChars)

        val all = summarizeAiUsage(snapshot, AiUsageTimeRange.ALL_TIME, nowMillis)
        assertEquals(6L, all.llmRequestCount)
        assertEquals(10_700L, all.llmTotalTokens)
        assertEquals(30_000L, all.ttsSynthesizedChars)
        assertEquals(5500L, all.ttsCacheSavedChars)
        assertEquals(10_000L, all.azureMonthlyCharsUsed)
        // ALL_TIME series groups by month and attaches subDays for drill-down
        val mayBar = all.llmSeries.first { it.key == "2026-05" }
        assertEquals(4200L, mayBar.totalTokens)
        assertEquals(2, mayBar.subDays.size)
        assertEquals("2026-05-15", mayBar.subDays.first().dateKey)
        assertEquals(1400L, mayBar.subDays.first().totalTokens)

        // THIS_WEEK (2026-05-15 is Friday -> natural week is Mon 2026-05-11 .. Sun 2026-05-17)
        val (weekStart, weekEnd) = naturalWeekBounds(nowMillis)
        assertEquals("2026-05-11", weekStart)
        assertEquals("2026-05-17", weekEnd)
        val week = summarizeAiUsage(snapshot, AiUsageTimeRange.THIS_WEEK, nowMillis)
        assertEquals(7, week.llmSeries.size)
        assertEquals("周一", week.llmSeries[0].shortLabel)
        assertEquals("周日", week.llmSeries[6].shortLabel)
        assertEquals(1400L, week.llmTotalTokens)
        assertEquals(1400L, week.llmSeries[4].totalTokens) // Friday
        assertTrue(week.llmSeries[5].isFuture) // Saturday
        assertTrue(week.llmSeries[6].isFuture) // Sunday
    }

    @Test
    fun `estimateTokensFromText and formatCompactCount handle edge cases`() {
        assertEquals(0, estimateTokensFromText("   "))
        assertTrue(estimateTokensFromText("今天有什么值得关注的新闻") > 10)
        assertTrue(estimateTokensFromText("Hello world from ReadYouAI") > 3)

        assertEquals("0", formatCompactCount(0))
        assertEquals("9,999", formatCompactCount(9_999))
        assertEquals("12.4K", formatCompactCount(12_400))
        assertEquals("1.25M", formatCompactCount(1_250_000))
    }

    @Test
    fun `detectAiBalanceProvider classifies major providers and relays`() {
        assertEquals(AiBalanceProviderType.DEEPSEEK, detectAiBalanceProvider("https://api.deepseek.com/v1"))
        assertEquals(AiBalanceProviderType.SILICONFLOW, detectAiBalanceProvider("https://api.siliconflow.cn/v1"))
        assertEquals(AiBalanceProviderType.OPENROUTER, detectAiBalanceProvider("https://openrouter.ai/api/v1"))
        assertEquals(AiBalanceProviderType.UNSUPPORTED, detectAiBalanceProvider("https://api.openai.com/v1"))
        assertEquals(
            AiBalanceProviderType.UNSUPPORTED,
            detectAiBalanceProvider("https://dashscope.aliyuncs.com/compatible-mode/v1"),
        )
        assertEquals(
            AiBalanceProviderType.UNSUPPORTED,
            detectAiBalanceProvider("https://ark.cn-beijing.volces.com/api/v3"),
        )
        assertEquals(
            AiBalanceProviderType.OPENAI_COMPATIBLE_RELAY,
            detectAiBalanceProvider("https://my-oneapi.example.com/v1"),
        )
        // Spoofed subdomain should not match official DeepSeek or SiliconFlow
        assertEquals(
            AiBalanceProviderType.OPENAI_COMPATIBLE_RELAY,
            detectAiBalanceProvider("https://deepseek.com.my-relay.example/v1"),
        )
        assertEquals(
            AiBalanceProviderType.UNSUPPORTED,
            detectAiBalanceProvider("https://api.groq.com/openai/v1"),
        )
    }

    @Test
    fun `balance JSON parsers handle explicit JsonNull fields without crashing`() {
        val dsWithNull =
            """{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"12.00","granted_balance":null,"topped_up_balance":null}]}"""
        val ds = parseDeepSeekBalanceJson(dsWithNull, "DeepSeek") as AiBalanceQueryResult.Available
        assertEquals("¥12.00", ds.primaryBalanceText)

        val sfWithNull =
            """{"code":20000,"data":{"balance":"8.00","chargeBalance":null,"totalBalance":"8.00"}}"""
        val sf = parseSiliconFlowBalanceJson(sfWithNull, "SiliconFlow", isCn = true) as AiBalanceQueryResult.Available
        assertEquals("¥8.00", sf.primaryBalanceText)

        val orWithNull = """{"data":{"total_credits":10.0,"total_usage":null}}"""
        val orRes = parseOpenRouterCreditsJson(orWithNull, "OpenRouter") as AiBalanceQueryResult.Available
        assertEquals("$10.00", orRes.primaryBalanceText)
    }

    @Test
    fun `summarizeAiUsage ALL_TIME caps 24-month window to include current month`() {
        val nowMillis = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse("2026-05-15 10:00")!!.time
        val snapshot =
            AiUsageSnapshot(
                llmBuckets =
                    listOf(
                        LlmUsageBucket("2022-01-01", AiUsageFeature.SUMMARY, "m", 1, 100, 50),
                        LlmUsageBucket("2026-05-15", AiUsageFeature.SUMMARY, "m", 1, 500, 200),
                    )
            )
        val all = summarizeAiUsage(snapshot, AiUsageTimeRange.ALL_TIME, nowMillis)
        assertTrue(all.llmSeries.any { it.key == "2026-05" && it.totalTokens == 700L })
        assertTrue(all.llmSeries.size <= 24)
    }

    @Test
    fun `balance JSON parsers extract amounts cleanly`() {
        val dsJson =
            """{"is_available":true,"balance_infos":[{"currency":"CNY","total_balance":"42.50","granted_balance":"10.00","topped_up_balance":"32.50"}]}"""
        val ds = parseDeepSeekBalanceJson(dsJson, "DeepSeek") as AiBalanceQueryResult.Available
        assertEquals("¥42.50", ds.primaryBalanceText)
        assertEquals("Top-up ¥32.50 · Granted ¥10.00", ds.detailText)

        val sfJson =
            """{"code":20000,"data":{"balance":"14.00","chargeBalance":"50.00","totalBalance":"64.00"}}"""
        val sf = parseSiliconFlowBalanceJson(sfJson, "SiliconFlow", isCn = true) as AiBalanceQueryResult.Available
        assertEquals("¥64.00", sf.primaryBalanceText)
        assertEquals("Charge ¥50.00 · Gift ¥14.00", sf.detailText)

        val orJson = """{"data":{"total_credits":25.0,"total_usage":6.25}}"""
        val orRes = parseOpenRouterCreditsJson(orJson, "OpenRouter") as AiBalanceQueryResult.Available
        assertEquals("$18.75", orRes.primaryBalanceText)
        assertEquals("Credits $25.00 · Used $6.25", orRes.detailText)
    }

    @Test
    fun `buildBalanceQueryTargets deduplicates presets sharing baseUrl and apiKey`() {
        val presets =
            listOf(
                AiConfigPreset(
                    id = "1",
                    name = "DeepSeek Chat",
                    provider = "deepseek",
                    baseUrl = "https://api.deepseek.com/v1",
                    apiKey = "sk-same",
                    model = "deepseek-chat",
                ),
                AiConfigPreset(
                    id = "2",
                    name = "DeepSeek Reasoner",
                    provider = "deepseek",
                    baseUrl = "https://api.deepseek.com/v1",
                    apiKey = "sk-same",
                    model = "deepseek-reasoner",
                ),
                AiConfigPreset(
                    id = "3",
                    name = "SiliconFlow",
                    provider = "siliconflow",
                    baseUrl = "https://api.siliconflow.cn/v1",
                    apiKey = "sk-other",
                    model = "Qwen/Qwen2.5-7B-Instruct",
                ),
            )
        val targets =
            buildBalanceQueryTargets(
                presets = presets,
                fallbackBaseUrl = "",
                fallbackApiKey = "",
                fallbackName = "Default",
            )
        assertEquals(2, targets.size)
        assertEquals("DeepSeek Chat / DeepSeek Reasoner", targets[0].displayName)
        assertEquals("SiliconFlow", targets[1].displayName)
    }
}
