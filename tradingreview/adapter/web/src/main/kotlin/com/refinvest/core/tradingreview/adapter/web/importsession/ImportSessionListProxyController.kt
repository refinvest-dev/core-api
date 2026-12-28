package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.adapter.web.ownerquery.sendStaged
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper

@RestController
@ConditionalOnProperty(prefix = "trading-review.import-session-list-proxy", name = ["enabled"], havingValue = "true")
class ImportSessionListProxyController(
    private val proxy: ProxyImportSessionListUseCase,
    private val mapper: ObjectMapper,
) {
    @GetMapping("/trading-books/{tradingBookId}/imports")
    fun list(request: HttpServletRequest, response: HttpServletResponse): ResponseEntity<*>? {
        if (request.method != "GET") return ResponseEntity.notFound().header("Cache-Control", "no-store").build<Void>()

        val trace = ImportSessionRelayResponse.trace(request)
        val query = try {
            ImportSessionListQueryParser.parse(request, trace)
        } catch (_: Exception) {
            return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
        }
        sendStaged(request, response, proxy.execute(query), trace.traceId, mapper)
        return null
    }
}
