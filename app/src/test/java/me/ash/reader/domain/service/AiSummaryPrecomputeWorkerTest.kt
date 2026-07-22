package me.ash.reader.domain.service

import org.junit.Assert.assertTrue
import org.junit.Test

class AiSummaryPrecomputeWorkerTest {

    @Test
    fun workerUsesTheConfiguredOneHundredTwentySecondLease() {
        assertTrue(AiSummaryPrecomputeWorker.summaryTimeoutSecondsForTest == 120L)
    }
}
