package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ImportSessionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.import-session-get-proxy", name = ["enabled"], havingValue = "true")
class ImportSessionGetProxyController(private val proxy: ProxyImportSessionGetUseCase) {
    @GetMapping("/trading-import-sessions/{importSessionId}")
    fun get(@PathVariable importSessionId: String, request: HttpServletRequest): Any {
        if (request.method != "GET") return ResponseEntity.notFound().header("Cache-Control", "no-store").build<Void>()

        val trace = trace(request)
        val sessionId = importSessionId.toLongOrNull()
        val path = request.requestURI.removePrefix(request.contextPath)
        if (sessionId == null || sessionId <= 0 || path != "$prefix$sessionId" || request.queryString != null ||
            request.contentLengthLong > 0 || request.getHeader("Transfer-Encoding") != null ||
            request.getHeader("Content-Encoding") != null || request.getHeader("Trailer") != null ||
            (request.protocol.startsWith("HTTP/2") && runCatching { request.inputStream.read() }.getOrNull() != -1)
        ) {
            return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
        }

        val call = proxy.execute(ImportSessionGetProxyQuery(sessionId, trace.parent, trace.state))
        return ImportSessionRelayResponse.defer(call, trace.traceId)
    }

    internal companion object {
        private const val prefix = "/trading-import-sessions/"

        fun trace(request: HttpServletRequest): TraceContextHeaders =
            request.getAttribute(TraceContextHeaders.REQUEST_ATTRIBUTE) as? TraceContextHeaders
                ?: TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())

        fun matches(request: HttpServletRequest): Boolean {
            val path = request.requestURI.removePrefix(request.contextPath)
            if (request.method != "GET" || !path.startsWith(prefix)) return false

            val id = path.removePrefix(prefix)
            return id.isNotEmpty() && '/' !in id
        }
    }
}
