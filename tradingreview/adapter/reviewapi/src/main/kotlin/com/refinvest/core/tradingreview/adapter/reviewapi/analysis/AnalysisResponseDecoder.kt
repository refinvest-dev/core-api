package com.refinvest.core.tradingreview.adapter.reviewapi.analysis

import com.refinvest.core.tradingreview.adapter.reviewapi.check
import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerResponseFraming
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse

// The response tables of ADR-102, ADR-106, ADR-107 and ADR-108. A body is relayed as it came or not at all; it is never cut.
internal class AnalysisResponseDecoder(private val operation: AnalysisOperation) {
    private val success = if (operation == AnalysisOperation.ADMIT) 202 else 200
    private val framing = OwnerResponseFraming(
        codes(operation), maxBytes = MAX_BYTES, successStatus = success, retryableCodes = setOf("CONCURRENT_MODIFICATION"),
        messages = messages, eitherRetryableCodes = setOf("RESULT_NOT_AVAILABLE"),
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(
        status: Int, body: ByteArray, trace: String, request: AnalysisRequest, cancelled: () -> Boolean,
    ): AnalysisRelayResult = try {
        require(request.operation == operation)
        if (status == success) {
            require(body.size in 1..MAX_BYTES && !cancelled())
            AnalysisShapes.response(request).check(body)
            require(!cancelled())
        } else {
            framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
        }
        AnalysisRelayResult.Relay(status, body)
    } catch (_: Exception) {
        AnalysisRelayResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    companion object {
        /** The relay limit of ADR-107. */
        const val MAX_BYTES = 2 * 1024 * 1024

        private val messages = mapOf(
            "RUN_TRADING_ANALYSIS_OUTCOME_UNKNOWN" to
                Regex.fromLiteral("분석 접수 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요."),
            "ANALYTICS_INPUT_UNAVAILABLE" to Regex.fromLiteral("이 거래 원장 버전에는 분석 입력 근거가 없습니다."),
            "ANALYSIS_TRADE_COUNT_EXCEEDED" to
                Regex("분석 기간의 거래가 [1-9][0-9]{0,18}건으로 한도 [1-9][0-9]{0,18}건을 넘습니다\\. 기간을 줄여 다시 요청하세요\\."),
        )

        // Internal 401 (service/delegation) and 403 CALLER_NOT_ALLOWED are deliberately absent: they become a public 502.
        private val common = mapOf(
            400 to setOf("REQUEST_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            410 to setOf("RESOURCE_DELETED"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )

        private fun codes(operation: AnalysisOperation): Map<Int, Set<String>> = when (operation) {
            AnalysisOperation.ADMIT -> common + mapOf(
                400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
                409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT", "RESOURCE_STATE_CONFLICT", "CONCURRENT_MODIFICATION"),
                422 to setOf("ANALYTICS_INPUT_UNAVAILABLE", "VERSION_UNAVAILABLE", "INVALID_ANALYSIS_CONFIG", "ANALYSIS_TRADE_COUNT_EXCEEDED"),
                503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "RUN_TRADING_ANALYSIS_OUTCOME_UNKNOWN"),
            )
            AnalysisOperation.RUN_READ, AnalysisOperation.RUNS_LIST -> common
            AnalysisOperation.REVIEW_READ, AnalysisOperation.METRIC_READ, AnalysisOperation.METRIC_PAIRS_LIST,
            AnalysisOperation.REVIEW_UNITS_LIST, AnalysisOperation.REVIEW_UNIT_READ, AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ ->
                common + (409 to setOf("RESULT_NOT_AVAILABLE"))
        }
    }
}
