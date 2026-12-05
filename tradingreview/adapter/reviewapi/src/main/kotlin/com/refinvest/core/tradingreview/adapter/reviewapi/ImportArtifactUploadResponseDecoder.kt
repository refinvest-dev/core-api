package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse

internal class ImportArtifactUploadResponseDecoder {
    private val projection = ImportSessionProjectionValidator()
    private val framing = OwnerResponseFraming(
        codes, "UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN", "Artifact 업로드 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.",
        maxBytes = MAX_BYTES, additionalSuccessStatuses = setOf(200),
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(status: Int, body: ByteArray, trace: String, sessionId: Long, cancelled: () -> Boolean): ImportSessionRelayResult = try {
        require(body.size in 1..MAX_BYTES)
        if (status in setOf(200, 201)) {
            projection.validateArtifact(body, sessionId.toString(), cancelled)
        } else {
            framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
        }
        ImportSessionRelayResult.Relay(status, body)
    } catch (_: Exception) {
        ImportSessionRelayResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    companion object {
        const val MAX_BYTES = 16 * 1024
        private val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT", "ARTIFACT_ROLE_CONFLICT", "RESOURCE_STATE_CONFLICT"),
            410 to setOf("RESOURCE_DELETED", "SOURCE_ARTIFACT_DELETED"),
            413 to setOf("FILE_TOO_LARGE"),
            415 to setOf("UNSUPPORTED_MEDIA_TYPE"),
            422 to setOf("CHECKSUM_MISMATCH"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "UPLOAD_IMPORT_ARTIFACT_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
    }
}
