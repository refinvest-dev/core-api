package com.refinvest.core.auth.adapter.web.error

import jakarta.servlet.http.HttpServletRequest

data class SecurityErrorResponse(
    val code: String,
    val message: String,
    val traceId: String = java.util.UUID.randomUUID().toString(),
    val retryable: Boolean = false,
) {
    fun withRequestTrace(request: HttpServletRequest): SecurityErrorResponse {
        val trace = request.getAttribute("com.refinvest.http.error-trace-id") as? String
        return if (trace == null) this else copy(traceId = trace)
    }
}
