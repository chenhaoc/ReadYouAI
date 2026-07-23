package me.ash.reader.ui.page.settings.troubleshooting

import java.util.Date
import me.ash.reader.domain.model.ai.AiSummaryRun
import me.ash.reader.domain.model.ai.AiSummaryRunProgress
import me.ash.reader.domain.model.ai.AiSummaryRunTrigger
import me.ash.reader.domain.model.ai.AiSummaryRunWithProgress
import org.junit.Assert.assertEquals
import org.junit.Test

class AiSummaryTroubleshootingFilterTest {
    @Test
    fun filtersAutomaticAndManualRuns() {
        val runs =
            listOf(
                run("auto-1", AiSummaryRunTrigger.AUTO_SYNC),
                run("manual-1", AiSummaryRunTrigger.MANUAL),
                run("auto-2", AiSummaryRunTrigger.AUTO_SYNC),
            )

        assertEquals(3, filterAiSummaryRuns(runs, AiSummaryRunFilter.ALL).size)
        assertEquals(
            listOf("auto-1", "auto-2"),
            filterAiSummaryRuns(runs, AiSummaryRunFilter.AUTOMATIC).map { it.run.id },
        )
        assertEquals(
            listOf("manual-1"),
            filterAiSummaryRuns(runs, AiSummaryRunFilter.MANUAL).map { it.run.id },
        )
    }

    private fun run(id: String, trigger: String) =
        AiSummaryRunWithProgress(
            run =
                AiSummaryRun(
                    id = id,
                    accountId = 1,
                    trigger = trigger,
                    syncRunId = null,
                    status = "COMPLETED",
                    supersededAt = null,
                    notificationSentAt = null,
                    createdAt = Date(1),
                    startedAt = Date(1),
                    completedAt = Date(2),
                ),
            progress = AiSummaryRunProgress(0, 0, 0, 0, 0, 0, 0),
        )
}
