package me.ash.reader.domain.service

import javax.inject.Inject
import me.ash.reader.infrastructure.preference.AiFeatureScene
import me.ash.reader.infrastructure.preference.isAiConfiguredFor
import me.ash.reader.infrastructure.preference.SettingsProvider

class PendingAiSummaryEnqueuer
@Inject
constructor(
    private val aiSummaryScheduler: AiSummaryScheduler,
    private val settingsProvider: SettingsProvider,
) {
    suspend fun enqueueUnreadBackfill(
        accountId: Int,
        requireBackfillOnSync: Boolean,
    ): BackfillResult {
        val settings = settingsProvider.settings
        if (!settings.canPrecomputeAiSummary()) return BackfillResult.Unavailable
        if (requireBackfillOnSync && !settings.aiBackgroundSummaryBackfillOnSync.value) {
            return BackfillResult.Disabled
        }

        return when (
            val result =
                aiSummaryScheduler.createManualRun(
                    accountId = accountId,
                    limit = settings.aiBackgroundSummaryLimit.limit,
                )
        ) {
            is AiSummaryScheduler.ManualRunResult.Created -> BackfillResult.Enqueued(result.selectedCount, result.runId)
            AiSummaryScheduler.ManualRunResult.Empty -> BackfillResult.Enqueued(0, null)
        }
    }

    private fun me.ash.reader.infrastructure.preference.Settings.canPrecomputeAiSummary(): Boolean =
        aiBackgroundSummary.value && isAiConfiguredFor(AiFeatureScene.SUMMARY)

    sealed interface BackfillResult {
        data class Enqueued(val count: Int, val runId: String?) : BackfillResult
        data object Disabled : BackfillResult
        data object Unavailable : BackfillResult
    }
}
