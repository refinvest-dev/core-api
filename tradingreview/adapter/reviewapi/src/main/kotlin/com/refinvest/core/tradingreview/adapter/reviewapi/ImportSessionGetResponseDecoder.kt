package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.net.http.HttpResponse

internal class ImportSessionGetResponseDecoder {
    private val projection = ImportSessionProjectionValidator()
    private val framing = OwnerResponseFraming(
        mapOf(
            400 to setOf("REQUEST_INVALID"),
            403 to setOf("MEMBER_ACCESS_DENIED"),
            404 to setOf("RESOURCE_NOT_FOUND"),
            410 to setOf("RESOURCE_DELETED"),
            500 to setOf("INTERNAL_ERROR"),
            503 to setOf("AUTHORITY_UNAVAILABLE", "TRADING_REVIEW_UNAVAILABLE"),
            504 to setOf("REQUEST_DEADLINE_EXCEEDED"),
        ),
        maxBytes = ImportSessionProjectionValidator.MAX_BYTES, successStatus = 200,
    )

    fun checkHeaders(info: HttpResponse.ResponseInfo) = framing.checkHeaders(info)

    fun decode(status: Int, body: ByteArray, trace: String, sessionId: Long, cancelled: () -> Boolean): ImportSessionRelayResult =
        try {
            if (status == 200) {
                projection.validate(body, cancelled) { id, _ -> id == sessionId.toString() }
            } else {
                framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
            }
            ImportSessionRelayResult.Relay(status, body)
        } catch (_: Exception) {
            ImportSessionRelayResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }
}
