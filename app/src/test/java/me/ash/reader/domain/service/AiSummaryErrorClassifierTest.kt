package me.ash.reader.domain.service

import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.infrastructure.net.ApiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiSummaryErrorClassifierTest {
    @Test
    fun classifiesCommonTransportAndApiFailures() {
        assertEquals(AiSummaryErrorType.DNS, AiSummaryErrorClassifier.classify(UnknownHostException()))
        assertEquals(AiSummaryErrorType.CONNECT, AiSummaryErrorClassifier.classify(ConnectException()))
        assertEquals(AiSummaryErrorType.TIMEOUT, AiSummaryErrorClassifier.classify(SocketTimeoutException()))
        assertEquals(
            AiSummaryErrorType.HTTP,
            AiSummaryErrorClassifier.classify(ApiResult.BizError(Exception("HTTP 500"))),
        )
        assertEquals(
            AiSummaryErrorType.EMPTY_RESPONSE,
            AiSummaryErrorClassifier.classify(
                ApiResult.BizError(Exception("Empty summary returned from API"))
            ),
        )
    }

    @Test
    fun cancellationMapsToInterruptedBeforeAnyBusinessErrorBranch() {
        // The precompute worker relies on this mapping for its NonCancellable settle path; if it
        // ever drifts to HTTP/UNKNOWN, cancelled runs would be misclassified in the ledger.
        assertEquals(
            AiSummaryErrorType.INTERRUPTED,
            AiSummaryErrorClassifier.classify(CancellationException("parent cancelled")),
        )
        // A BizError wrapping a CancellationException must still classify as INTERRUPTED, not HTTP.
        assertEquals(
            AiSummaryErrorType.INTERRUPTED,
            AiSummaryErrorClassifier.classify(
                ApiResult.BizError(CancellationException("parent cancelled")),
            ),
        )
    }

    @Test
    fun socketExceptionMapsToConnect() {
        assertEquals(
            AiSummaryErrorType.CONNECT,
            AiSummaryErrorClassifier.classify(object : SocketException() {}),
        )
    }

    @Test
    fun messageFallbackDetectsTimeoutAndParseHints() {
        assertEquals(
            AiSummaryErrorType.TIMEOUT,
            AiSummaryErrorClassifier.classify(RuntimeException("connect timed out")),
        )
        assertEquals(
            AiSummaryErrorType.PARSE,
            AiSummaryErrorClassifier.classify(RuntimeException("unexpected json token")),
        )
    }

    @Test
    fun successClassifiesAsUnknownToSignalNothingToRecord() {
        assertEquals(
            AiSummaryErrorType.UNKNOWN,
            AiSummaryErrorClassifier.classify(ApiResult.Success(Unit)),
        )
    }

    @Test
    fun networkErrorClassifiesItsUnderlyingCause() {
        assertEquals(
            AiSummaryErrorType.DNS,
            AiSummaryErrorClassifier.classify(ApiResult.NetworkError(UnknownHostException())),
        )
    }

    @Test
    fun sanitizerRedactsCredentialsAndBoundsStoredText() {
        val message =
            "Authorization: Bearer secret-token api_key=another-secret third-secret\n" +
                "x".repeat(800)
        val sanitized = AiSummaryErrorClassifier.sanitize(message, listOf("third-secret")).orEmpty()

        assertFalse(sanitized.contains("secret-token"))
        assertFalse(sanitized.contains("another-secret"))
        assertFalse(sanitized.contains("third-secret"))
        assertTrue(sanitized.length <= 500)
    }
}

