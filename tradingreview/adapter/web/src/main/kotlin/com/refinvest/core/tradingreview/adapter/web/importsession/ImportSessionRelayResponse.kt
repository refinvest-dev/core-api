package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.adapter.web.ownerquery.deferRelay
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.context.request.async.DeferredResult

internal object ImportSessionRelayResponse {
    fun trace(request: HttpServletRequest): TraceContextHeaders =
        request.getAttribute(TraceContextHeaders.REQUEST_ATTRIBUTE) as? TraceContextHeaders
            ?: TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())

    fun defer(call: ImportSessionRelayCall, trace: String, releaseBody: () -> Unit = {}): DeferredResult<ResponseEntity<*>> =
        deferRelay(call.result, call.timeout, call::cancel, releaseBody, respond = { respond(it, trace) },
            expired = { failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, trace) })

    private fun respond(result: ImportSessionRelayResult?, trace: String) = when (result) {
        is ImportSessionRelayResult.Relay -> ResponseEntity.status(result.status)
            .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(result.body)
        is ImportSessionRelayResult.Failure -> failure(result.kind, trace)
        ImportSessionRelayResult.UploadTooLarge -> error(413, "FILE_TOO_LARGE", trace)
        null -> failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, trace)
    }

    fun failure(kind: OwnerMetadataFailure, trace: String) = when (kind) {
        OwnerMetadataFailure.INVALID_REQUEST -> error(400, "REQUEST_INVALID", trace)
        OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE -> error(503, "TRADING_REVIEW_UNAVAILABLE", trace)
        OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED -> error(504, "REQUEST_DEADLINE_EXCEEDED", trace)
        else -> error(502, "UPSTREAM_SERVICE_ERROR", trace)
    }

    fun error(status: Int, code: String, trace: String) = ResponseEntity.status(status)
        .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON)
        .body(Error(code, "요청을 처리할 수 없습니다.", trace, status in 502..504))

    data class Error(val code: String, val message: String, val traceId: String, val retryable: Boolean)

}
