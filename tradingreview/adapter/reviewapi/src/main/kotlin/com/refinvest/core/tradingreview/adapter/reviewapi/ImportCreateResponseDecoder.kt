package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse

internal class ImportCreateResponseDecoder {
    private val projection = ImportSessionProjectionValidator()
    private val framing = OwnerResponseFraming(
        codes, "CREATE_IMPORT_SESSION_OUTCOME_UNKNOWN", "ImportSession 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.",
        maxBytes = MAX_BYTES,
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(status: Int, body: ByteArray, trace: String, bookId: Long, cancelled: () -> Boolean): ImportSessionRelayResult = try {
        if (status == 201) {
            projection.validate(body, cancelled) { _, book -> book == bookId.toString() }
        } else {
            framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
        }
        ImportSessionRelayResult.Relay(status, body)
    } catch (_: Exception) {
        ImportSessionRelayResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    companion object {
        const val MAX_BYTES = ImportSessionProjectionValidator.MAX_BYTES
        private val codes = mapOf(
            400 to setOf("REQUEST_INVALID", "IDEMPOTENCY_KEY_INVALID"), 403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"), 409 to setOf("IDEMPOTENCY_PAYLOAD_CONFLICT"), 410 to setOf("RESOURCE_DELETED"),
            422 to setOf("SOURCE_TIMEZONE_INVALID", "REVIEW_TIMEZONE_INVALID", "POSITION_MODE_UNSUPPORTED", "VERSION_UNAVAILABLE"),
            500 to setOf("INTERNAL_ERROR"), 503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE", "CREATE_IMPORT_SESSION_OUTCOME_UNKNOWN"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        )
    }
}
