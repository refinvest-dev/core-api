package com.refinvest.core.tradingreview.adapter.web.ledgerrevision

import com.refinvest.core.tradingreview.adapter.web.analysis.AnalysisReadInput
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionRelayResponse
import com.refinvest.core.tradingreview.adapter.web.ownerquery.sendStaged
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.LedgerRevisionListProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

@RestController
@ConditionalOnProperty(prefix = "trading-review.ledger-revision-list-proxy", name = ["enabled"], havingValue = "true")
class LedgerRevisionListProxyController(
    private val proxy: ProxyLedgerRevisionListUseCase,
    private val mapper: ObjectMapper,
) {
    @GetMapping("/trading-books/{tradingBookId}/ledger-revisions")
    fun list(request: HttpServletRequest, response: HttpServletResponse): ResponseEntity<*>? {
        if (request.method != "GET") return ResponseEntity.notFound().header("Cache-Control", "no-store").build<Void>()

        val trace = ImportSessionRelayResponse.trace(request)
        val query = try {
            query(request, trace)
        } catch (_: Exception) {
            return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
        }
        sendStaged(request, response, proxy.execute(query), trace.traceId, mapper)
        return null
    }

    private fun query(request: HttpServletRequest, trace: TraceContextHeaders): LedgerRevisionListProxyQuery {
        val written = requireNotNull(LedgerRevisionProxyRoute.LIST.id(request))
        val bookId = requireNotNull(written.toLongOrNull())
        require(bookId > 0 && written == bookId.toString())
        val input = AnalysisReadInput.page(request)
        require(input.size in 1..100)
        return LedgerRevisionListProxyQuery(bookId, input.page, input.size, trace.parent, trace.state)
    }
}
