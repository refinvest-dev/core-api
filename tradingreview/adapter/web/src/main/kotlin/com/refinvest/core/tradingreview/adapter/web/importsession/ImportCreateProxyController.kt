package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.adapter.web.ownerquery.OwnerWriteBody
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ImportCreateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ProxyImportCreateUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.http.server.ServletServerHttpRequest
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.import-create-proxy", name = ["enabled"], havingValue = "true")
class ImportCreateProxyController(private val proxy: ProxyImportCreateUseCase) {
    @PostMapping("/trading-books/{tradingBookId}/imports")
    fun create(@PathVariable tradingBookId: String, request: HttpServletRequest): Any {
        val trace = request.getAttribute(TraceContextHeaders.REQUEST_ATTRIBUTE) as? TraceContextHeaders
            ?: TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())
        val bookId = tradingBookId.toLongOrNull()
        val path = request.requestURI.removePrefix(request.contextPath)
        if (bookId == null || bookId <= 0 || path != "$prefix$bookId$suffix" || request.queryString != null) {
            return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
        }

        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key == null || !keyPattern.matches(key)) return ImportSessionRelayResponse.error(400, "IDEMPOTENCY_KEY_INVALID", trace.traceId)
        val body = try {
            require(request.getHeaders("Content-Type").toList().size == 1)
            OwnerWriteBody.validatedBytes(ServletServerHttpRequest(request), required, nullable, 8192) { name, value ->
                val scalars = value.codePointCount(0, value.length)
                when (name) {
                    "clientRequestReference" -> require(scalars <= 100)
                    "dataPolicyVersion" -> require(scalars in 1..200)
                }
            }.also { require(!request.isTrailerFieldsReady || request.trailerFields.isEmpty()) }
        } catch (_: Exception) {
            return ImportSessionRelayResponse.error(400, "REQUEST_INVALID", trace.traceId)
        }

        val call = proxy.execute(ImportCreateProxyCommand(bookId, body, key, trace.parent, trace.state))
        return ImportSessionRelayResponse.defer(call, trace.traceId)
    }

    internal companion object {
        private const val prefix = "/trading-books/"
        private const val suffix = "/imports"
        private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
        private val required = setOf("sourceTimezone", "reviewTimezone", "declaredPositionMode")
        private val nullable = setOf("dataPolicyVersion", "clientRequestReference")

        fun isCreate(request: HttpServletRequest): Boolean {
            val path = request.requestURI.removePrefix(request.contextPath)
            if (request.method != "POST" || !path.startsWith(prefix) || !path.endsWith(suffix)) return false
            return path.removePrefix(prefix).removeSuffix(suffix).let { it.isNotEmpty() && '/' !in it }
        }
    }
}
