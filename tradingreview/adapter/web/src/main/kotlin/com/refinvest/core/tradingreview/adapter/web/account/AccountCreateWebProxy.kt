package com.refinvest.core.tradingreview.adapter.web.account

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.account.create.AccountCreateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import jakarta.servlet.http.HttpServletRequest
import java.util.concurrent.CancellationException
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.context.request.async.DeferredResult

internal object AccountCreateWebProxy {
    fun isCreate(request: HttpServletRequest) = request.method == "POST" &&
        request.requestURI.removePrefix(request.contextPath) == "/trading-accounts"

    fun invalid(request: HttpServletRequest): ResponseEntity<Error> = error(400, "REQUEST_INVALID", trace(request).traceId)

    fun respond(proxy: ProxyAccountCreateUseCase, dto: CreateTradingAccountRequest, request: HttpServletRequest): Any {
        val trace = trace(request)
        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key == null || !keyPattern.matches(key)) {
            return error(400, "IDEMPOTENCY_KEY_INVALID", trace.traceId)
        }
        if (request.queryString != null || dto.venue.name != "BINANCE" || dto.displayName.length !in 1..100 ||
            '\u0000' in dto.displayName || !Charsets.UTF_8.newEncoder().canEncode(dto.displayName)
        ) {
            return error(400, "REQUEST_INVALID", trace.traceId)
        }

        val call = proxy.execute(AccountCreateProxyCommand(dto.venue.name, dto.displayName, key, trace.parent, trace.state))
        val deferred = DeferredResult<ResponseEntity<*>>(call.timeout.toMillis().coerceAtLeast(1))
        deferred.onTimeout {
            deferred.setResult(failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, trace.traceId))
            call.cancel()
        }
        deferred.onError { call.cancel() }
        deferred.onCompletion { call.cancel() }
        call.result.whenComplete { result, cause ->
            if (cause !is CancellationException) {
                val response = when {
                    cause != null || result == null -> failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, trace.traceId)
                    result is AccountCreateResult.Relay -> ResponseEntity.status(result.status)
                        .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(result.body)
                    result is AccountCreateResult.Failure -> failure(result.kind, trace.traceId)
                    else -> failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, trace.traceId)
                }
                deferred.setResult(response)
            }
        }
        return deferred
    }

    private fun trace(request: HttpServletRequest) = TraceContextHeaders.start(
        request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList(),
    )

    private fun failure(kind: OwnerMetadataFailure, traceId: String) = when (kind) {
        OwnerMetadataFailure.INVALID_REQUEST -> error(400, "REQUEST_INVALID", traceId)
        OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE -> error(503, "TRADING_REVIEW_UNAVAILABLE", traceId, retryable = true)
        OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED -> error(504, "REQUEST_DEADLINE_EXCEEDED", traceId, retryable = true)
        else -> error(502, "UPSTREAM_SERVICE_ERROR", traceId)
    }

    private fun error(status: Int, code: String, traceId: String, retryable: Boolean = false) =
        ResponseEntity.status(status).header("Cache-Control", "no-store")
            .body(Error(code, "요청을 처리할 수 없습니다.", traceId, retryable))

    data class Error(val code: String, val message: String, val traceId: String, val retryable: Boolean)

    private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
}
