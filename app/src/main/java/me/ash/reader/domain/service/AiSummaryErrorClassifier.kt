package me.ash.reader.domain.service

import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import me.ash.reader.domain.model.ai.AiSummaryErrorType
import me.ash.reader.infrastructure.net.ApiResult

/** Maps transport/API failures to stable, privacy-safe values stored in the run ledger. */
object AiSummaryErrorClassifier {
    private const val MAX_MESSAGE_LENGTH = 500

    fun classify(result: ApiResult<*>): String =
        when (result) {
            is ApiResult.BizError -> classify(result.exception, businessError = true)
            is ApiResult.NetworkError -> classify(result.exception)
            is ApiResult.UnknownError -> classify(result.throwable)
            is ApiResult.Success -> AiSummaryErrorType.UNKNOWN
        }

    fun classify(error: Throwable, businessError: Boolean = false): String {
        if (error is CancellationException) return AiSummaryErrorType.INTERRUPTED
        if (businessError) {
            return if (isEmptyResponse(error)) AiSummaryErrorType.EMPTY_RESPONSE
            else AiSummaryErrorType.HTTP
        }
        return when (error) {
            is UnknownHostException -> AiSummaryErrorType.DNS
            is ConnectException -> AiSummaryErrorType.CONNECT
            is SocketTimeoutException -> AiSummaryErrorType.TIMEOUT
            is java.net.SocketException -> AiSummaryErrorType.CONNECT
            else -> {
                val message = error.message.orEmpty().lowercase()
                when {
                    "unknownhost" in message || "unable to resolve" in message || "no address associated" in message ->
                        AiSummaryErrorType.DNS
                    "timeout" in message || "timed out" in message -> AiSummaryErrorType.TIMEOUT
                    "connect" in message || error is IOException -> AiSummaryErrorType.CONNECT
                    "json" in message || "parse" in message -> AiSummaryErrorType.PARSE
                    else -> AiSummaryErrorType.UNKNOWN
                }
            }
        }
    }

    fun sanitize(message: String?, secrets: Collection<String> = emptyList()): String? {
        if (message == null) return null
        val redactedSecrets =
            secrets
                .asSequence()
                .filter(String::isNotBlank)
                .fold(message) { result, secret -> result.replace(secret, "[REDACTED]") }
        val sanitized =
            redactedSecrets
                .replace(
                    Regex("(?i)(authorization\\s*[:=]\\s*(?:bearer\\s+)?)[^\\s,;]+"),
                    "$1[REDACTED]",
                )
                .replace(
                    Regex("(?i)((?:api[-_ ]?key|token|access[-_ ]?token|secret)\\s*[:=]\\s*)[^\\s,;]+"),
                    "$1[REDACTED]",
                )
                .replace(
                    Regex("(?i)([?&](?:api[-_ ]?key|token|access[-_ ]?token)=)[^&\\s]+"),
                    "$1[REDACTED]",
                )
                .replace(Regex("[\\r\\n\\t]+"), " ")
                .trim()
        return sanitized.take(MAX_MESSAGE_LENGTH).ifBlank { null }
    }

    private fun isEmptyResponse(error: Throwable): Boolean {
        val message = error.message.orEmpty().lowercase()
        return "empty summary" in message ||
            "no choices" in message ||
            "no content returned" in message
    }
}
