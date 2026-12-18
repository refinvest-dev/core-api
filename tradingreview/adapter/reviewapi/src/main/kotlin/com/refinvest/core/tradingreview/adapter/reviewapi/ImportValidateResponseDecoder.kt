package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse

// ADR-099 response table. Success is 202 with the full current Session, which may already be terminal on a replay.
internal class ImportValidateResponseDecoder {
    private val projection = ImportSessionProjectionValidator()
    private val framing = OwnerResponseFraming(
        codes, "VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN", "검증 접수 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.",
        maxBytes = MAX_BYTES, successStatus = 202, retryableCodes = setOf("CONCURRENT_MODIFICATION"),
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(status: Int, body: ByteArray, trace: String, sessionId: Long, cancelled: () -> Boolean): ImportSessionRelayResult = try {
        if (status == 202) {
            projection.validate(body, cancelled) { id, _ -> id == sessionId.toString() }
        } else {
            framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
        }
        ImportSessionRelayResult.Relay(status, body)
    } catch (_: Exception) {
        ImportSessionRelayResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    companion object {
        const val MAX_BYTES = ImportSessionProjectionValidator.MAX_BYTES

        // Internal 401 (service/delegation) and 403 CALLER_NOT_ALLOWED are deliberately absent: they become a public 502.
        private val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT", "RESOURCE_STATE_CONFLICT", "ARTIFACT_ROLE_CONFLICT", "CONCURRENT_MODIFICATION"),
            410 to setOf("RESOURCE_DELETED", "SOURCE_ARTIFACT_EXPIRED", "SOURCE_ARTIFACT_DELETED"),
            422 to setOf("MISSING_REQUIRED_ARTIFACT", "VERSION_UNAVAILABLE"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "VALIDATE_IMPORT_SESSION_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
    }
}
