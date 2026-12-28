package com.refinvest.core.tradingreview.adapter.web.ledgerrevision

import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisReadInput
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionRelayResponse
import com.refinvest.core.tradingreview.adapter.web.ownerquery.deferRelay
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.LedgerRevisionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.ledger-revision-get-proxy", name = ["enabled"], havingValue = "true")
class LedgerRevisionGetProxyController(private val proxy: ProxyLedgerRevisionGetUseCase) {
    @GetMapping("/ledger-revisions/{ledgerRevisionId}")
    fun get(request: HttpServletRequest): Any {
        if (request.method != "GET") return ResponseEntity.notFound().header("Cache-Control", "no-store").build<Void>()

        val trace = ImportSessionRelayResponse.trace(request)
        val id = try {
            AnalysisReadInput.requireNone(request)
            requireNotNull(LedgerRevisionProxyRoute.GET.id(request)).also { require(idPattern.matches(it)) }
        } catch (_: Exception) {
            return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
        }

        val call = proxy.execute(LedgerRevisionGetProxyQuery(id, trace.parent, trace.state))
        return deferRelay(call.result, call.timeout, call::cancel, releaseBody = {}, respond = { respond(it, trace.traceId) },
            expired = { ImportSessionRelayResponse.failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, trace.traceId) })
    }

    private fun respond(result: LedgerRevisionRelayResult?, trace: String): ResponseEntity<*> = when (result) {
        is LedgerRevisionRelayResult.Relay -> ResponseEntity.status(result.status)
            .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(result.body)
        is LedgerRevisionRelayResult.Failure -> ImportSessionRelayResponse.failure(result.kind, trace)
        null -> ImportSessionRelayResponse.failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, trace)
    }

    private companion object {
        val idPattern = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
    }
}
