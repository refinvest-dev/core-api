package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ImportValidateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.server.ServletServerHttpRequest
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

// Selected: Go owns the write. The Kotlin validate use case is not wired and there is no fallback to it.
@RestController
@ConditionalOnProperty(prefix = "trading-review.import-validate-proxy", name = ["enabled"], havingValue = "true")
class ImportValidateProxyController(private val proxy: ProxyImportValidateUseCase) {
    @PostMapping("/trading-import-sessions/{importSessionId}/validation")
    fun validate(@PathVariable importSessionId: String, request: HttpServletRequest): Any {
        val trace = ImportSessionRelayResponse.trace(request)
        fun error(status: Int, code: String) = ImportSessionRelayResponse.error(status, code, trace.traceId)
        val sessionId = importSessionId.toLongOrNull()
        // Canonical positive int64 only (`x-path-profile: canonical-positive-int64-path`): `007`, `+7`, `0x7` are not relayed.
        if (sessionId == null || sessionId <= 0 || path(request) != "$prefix$sessionId$suffix" || request.queryString != null) {
            return error(400, "REQUEST_INVALID")
        }

        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key == null || !keyPattern.matches(key)) return error(400, "IDEMPOTENCY_KEY_INVALID")
        val body = try {
            require(request.getHeaders("Content-Type").toList().size == 1)
            ImportValidateBody.validatedBytes(ServletServerHttpRequest(request))
                .also { require(!request.isTrailerFieldsReady || request.trailerFields.isEmpty()) }
        } catch (_: Exception) {
            return error(400, "REQUEST_INVALID")
        }

        val call = proxy.execute(ImportValidateProxyCommand(sessionId, body, key, trace.parent, trace.state))
        return ImportSessionRelayResponse.defer(call, trace.traceId)
    }

    internal companion object {
        private const val prefix = "/trading-import-sessions/"
        private const val suffix = "/validation"
        private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")

        private fun path(request: HttpServletRequest) = request.requestURI.removePrefix(request.contextPath)

        fun matches(request: HttpServletRequest): Boolean {
            val target = path(request)
            return request.method == "POST" && target.startsWith(prefix) && target.endsWith(suffix) &&
                target.removePrefix(prefix).removeSuffix(suffix).let { it.isNotEmpty() && '/' !in it }
        }
    }
}
