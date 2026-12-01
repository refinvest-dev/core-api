package com.refinvest.core.auth.adapter.web.error

import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class JsonAuthenticationEntryPoint(
    private val objectMapper: ObjectMapper,
) : AuthenticationEntryPoint {
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authenticationException: AuthenticationException,
    ) {
        response.status = HttpStatus.UNAUTHORIZED.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        val trading = request.requestURI.startsWith("/trading-")
        val error = SecurityErrorResponse(
            if (trading) "AUTHENTICATION_REQUIRED" else "UNAUTHORIZED", "Authentication is required")
        objectMapper.writeValue(response.outputStream, error.withRequestTrace(request))
    }
}
