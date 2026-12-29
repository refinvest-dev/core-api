package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse

// ADR-110 response table. Success is 202 with the full current Session, which may already be terminal on a replay.
internal class ImportRetryResponseDecoder {
    private val projection = ImportSessionProjectionValidator()
    private val framing = OwnerResponseFraming(
        codes, "RETRY_IMPORT_SESSION_OUTCOME_UNKNOWN", "ImportSession 재시도 접수 결과를 확인할 수 없습니다. 같은 키로 다시 시도해 주세요.",
        maxBytes = MAX_BYTES, successStatus = 202, retryableCodes = setOf("CONCURRENT_MODIFICATION"),
        messages = goneMessages, userActions = mapOf(410 to goneActions),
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

        // A 410 tells the owner whether uploading the original again helps.
        private val goneActions = mapOf(
            "SOURCE_ARTIFACT_EXPIRED" to "REUPLOAD_REQUIRED",
            "SOURCE_ARTIFACT_DELETED" to "REUPLOAD_REQUIRED",
            "RESOURCE_DELETED" to "NONE",
        )
        private val goneMessages = mapOf(
            "SOURCE_ARTIFACT_EXPIRED" to Regex.fromLiteral("원본을 다시 업로드해 주세요."),
            "SOURCE_ARTIFACT_DELETED" to Regex.fromLiteral("원본을 다시 업로드해 주세요."),
            "RESOURCE_DELETED" to Regex.fromLiteral("삭제된 자료입니다."),
        )

        // Internal 401 (service/delegation) and 403 CALLER_NOT_ALLOWED are deliberately absent: they become a public 502.
        private val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT", "RESOURCE_STATE_CONFLICT", "ARTIFACT_IDENTITY_CONFLICT", "CONCURRENT_MODIFICATION"),
            410 to goneActions.keys,
            422 to setOf("VERSION_UNAVAILABLE"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "RETRY_IMPORT_SESSION_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
    }
}
