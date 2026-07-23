package me.ash.reader.domain.service

import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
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
