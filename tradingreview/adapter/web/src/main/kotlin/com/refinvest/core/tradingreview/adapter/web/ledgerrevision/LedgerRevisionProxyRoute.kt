package com.refinvest.core.tradingreview.adapter.web.ledgerrevision

import jakarta.servlet.http.HttpServletRequest
import org.springframework.core.env.Environment

/** The public route of each LedgerRevision read, the setting that selects it and the controller that serves it. */
enum class LedgerRevisionProxyRoute(val flag: String, path: String, val controller: Class<*>) {
    GET("ledger-revision-get-proxy", "/ledger-revisions/([^/]+)", LedgerRevisionGetProxyController::class.java),
    LIST("ledger-revision-list-proxy", "/trading-books/([^/]+)/ledger-revisions", LedgerRevisionListProxyController::class.java);

    private val pattern = Regex(path)

    /** The ID of the path as the browser wrote it, or null when the path is spelled differently. */
    internal fun id(request: HttpServletRequest): String? =
        pattern.matchEntire(request.requestURI.removePrefix(request.contextPath))?.groupValues?.get(1)

    // Spring also maps HEAD to a GET handler.
    fun matches(request: HttpServletRequest): Boolean = request.method == "GET" && id(request) != null

    fun isSelected(environment: Environment): Boolean =
        environment.getProperty("trading-review.$flag.enabled").equals("true", ignoreCase = true)
}
