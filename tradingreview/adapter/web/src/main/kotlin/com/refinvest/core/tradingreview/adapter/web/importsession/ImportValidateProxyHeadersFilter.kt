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

// Keeps no-store and one trace on authentication/CSRF failures that are answered before the controller runs.
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(prefix = "trading-review.import-validate-proxy", name = ["enabled"], havingValue = "true")
class ImportValidateProxyHeadersFilter : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (ImportValidateProxyController.matches(request)) {
            response.setHeader("Cache-Control", "no-store")
            val trace = TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())
            request.setAttribute(TraceContextHeaders.REQUEST_ATTRIBUTE, trace)
            request.setAttribute("com.refinvest.http.error-trace-id", trace.traceId)
        }
        chain.doFilter(request, response)
    }
}
