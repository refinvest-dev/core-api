package com.refinvest.core.tradingreview.adapter.web.ownerquery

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
@ConditionalOnProperty(prefix = "trading-review.book-list-proxy", name = ["enabled"], havingValue = "true")
class BookListProxyHeadersFilter : OncePerRequestFilter() {
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val path = request.requestURI.removePrefix(request.contextPath)
        if ((request.method == "GET" || request.method == "HEAD") && route.matches(path)) {
            response.setHeader("Cache-Control", "no-store")
        }
        chain.doFilter(request, response)
    }

    private companion object {
        // Match the route shape before authentication. The controller validates the raw parent.
        val route = Regex("/trading-accounts/[^/]+/books")
    }
}
