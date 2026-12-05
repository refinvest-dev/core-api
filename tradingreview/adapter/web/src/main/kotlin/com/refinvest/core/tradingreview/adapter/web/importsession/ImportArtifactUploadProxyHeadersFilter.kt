package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(prefix = "trading-review.import-artifact-upload-proxy", name = ["enabled"], havingValue = "true")
class ImportArtifactUploadProxyHeadersFilter : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (ImportArtifactUploadProxyController.matches(request)) {
            response.setHeader("Cache-Control", "no-store")
            val trace = ImportSessionRelayResponse.trace(request)
            request.setAttribute(TraceContextHeaders.REQUEST_ATTRIBUTE, trace)
            request.setAttribute("com.refinvest.http.error-trace-id", trace.traceId)
        }
        chain.doFilter(request, response)
    }
}
