package me.ash.reader.domain.service

import androidx.work.WorkInfo
import java.util.Date
import me.ash.reader.domain.model.ai.AiSummaryWorkerState
import org.junit.Assert.assertEquals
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

    @Test
    fun leaseRecoveryWaitsForTheEarliestRunningLease() {
        assertEquals(
            10_000L,
            aiSummaryLeaseRecoveryDelayMs(Date(20_000), Date(10_000)),
        )
        assertEquals(
            0L,
            aiSummaryLeaseRecoveryDelayMs(Date(5_000), Date(10_000)),
        )
    }

    @Test
    fun workerStateDistinguishesRunningWaitingAndFinished() {
        assertEquals(
            AiSummaryWorkerState.RUNNING,
            resolveAiSummaryWorkerState(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING)),
        )
        assertEquals(
            AiSummaryWorkerState.WAITING,
            resolveAiSummaryWorkerState(listOf(WorkInfo.State.BLOCKED, WorkInfo.State.ENQUEUED)),
        )
        assertEquals(
            AiSummaryWorkerState.FINISHED,
            resolveAiSummaryWorkerState(listOf(WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED)),
        )
    }
}
