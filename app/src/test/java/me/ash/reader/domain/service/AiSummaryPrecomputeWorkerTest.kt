package me.ash.reader.domain.service

import org.junit.Assert.assertTrue
import org.junit.Test

class AiSummaryPrecomputeWorkerTest {

    @Test
    fun workerUsesSafeLeasesForOneHundredTwentySecondRequests() {
        assertTrue(AiSummaryPrecomputeWorker.requestTimeoutSecondsForTest == 120L)
        assertTrue(AiSummaryPrecomputeWorker.activeLeaseSecondsForTest > 120L)
        assertTrue(AiSummaryPrecomputeWorker.segmentLeaseSecondsForTest >= 600L)
        assertTrue(AiSummaryPrecomputeWorker.segmentSizeForTest == 12)
        assertTrue(AiSummaryPrecomputeWorker.maxParallelismForTest == 3)
    }
}
