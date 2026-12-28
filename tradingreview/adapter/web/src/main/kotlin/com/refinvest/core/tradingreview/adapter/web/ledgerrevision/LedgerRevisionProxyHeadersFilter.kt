package com.refinvest.core.tradingreview.adapter.web.ledgerrevision

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.context.annotation.Conditional
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

// Keeps no-store and one trace on authentication failures of the selected routes, answered before a controller runs.
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@Conditional(LedgerRevisionProxySelected::class)
class LedgerRevisionProxyHeadersFilter(environment: Environment) : OncePerRequestFilter() {
    private val routes = LedgerRevisionProxyRoute.entries.filter { it.isSelected(environment) }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        if (routes.any { it.matches(request) }) {
            response.setHeader("Cache-Control", "no-store")
            val trace = TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())
            request.setAttribute(TraceContextHeaders.REQUEST_ATTRIBUTE, trace)
            request.setAttribute("com.refinvest.http.error-trace-id", trace.traceId)
        }
        chain.doFilter(request, response)
    }
}
