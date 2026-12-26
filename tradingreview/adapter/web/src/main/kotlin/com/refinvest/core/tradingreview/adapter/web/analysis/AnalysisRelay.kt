package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionRelayResponse
import com.refinvest.core.tradingreview.adapter.web.ownerquery.deferRelay
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.AnalysisProxyCommand
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity

internal class InvalidIdempotencyKey : IllegalArgumentException()

// Go owns the operation. A refused or failed relay is answered here; there is no Core implementation to fall back to.
internal fun ProxyAnalysisUseCase.relay(
    http: HttpServletRequest, route: AnalysisProxyRoute, read: (ids: List<String>) -> AnalysisRequest,
): Any {
    // Spring also maps HEAD to a GET handler.
    if (http.method != route.method) return ResponseEntity.notFound().header("Cache-Control", "no-store").build<Void>()

    val trace = ImportSessionRelayResponse.trace(http)
    val request = try {
        read(requireNotNull(route.ids(http)))
    } catch (_: InvalidIdempotencyKey) {
        return ImportSessionRelayResponse.error(400, "IDEMPOTENCY_KEY_INVALID", trace.traceId)
    } catch (_: Exception) {
        return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
    }

    val call = execute(AnalysisProxyCommand(request, trace.parent, trace.state))
    return deferRelay(call.result, call.timeout, call::cancel, releaseBody = {}, respond = { respond(it, trace.traceId) },
        expired = { ImportSessionRelayResponse.failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, trace.traceId) })
}

private fun respond(result: AnalysisRelayResult?, trace: String): ResponseEntity<*> = when (result) {
    is AnalysisRelayResult.Relay -> ResponseEntity.status(result.status)
        .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(result.body)
    is AnalysisRelayResult.Failure -> ImportSessionRelayResponse.failure(result.kind, trace)
    null -> ImportSessionRelayResponse.failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, trace)
}
