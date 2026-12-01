package com.refinvest.core.auth.adapter.web.error

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.csrf.CsrfException
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class JsonAccessDeniedHandler(
    private val objectMapper: ObjectMapper,
) : AccessDeniedHandler {
    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        response.status = HttpStatus.FORBIDDEN.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        val csrf = request.requestURI.startsWith("/trading-") && accessDeniedException is CsrfException
        val error = SecurityErrorResponse(
            if (csrf) "CSRF_VALIDATION_FAILED" else "FORBIDDEN", "Access is denied")
        objectMapper.writeValue(response.outputStream, error.withRequestTrace(request))
    }
}
