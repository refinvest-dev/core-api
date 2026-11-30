package com.refinvest.core.tradingreview.adapter.web.book

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.book.create.BookCreateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import jakarta.servlet.http.HttpServletRequest
import java.util.concurrent.CancellationException
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.context.request.async.DeferredResult

internal object BookCreateWebProxy {
    fun isCreate(request: HttpServletRequest): Boolean {
        if (request.method != "POST") return false
        val path = request.requestURI.removePrefix(request.contextPath)
        if (!path.startsWith(prefix) || !path.endsWith(suffix)) return false
        val parent = path.removePrefix(prefix).removeSuffix(suffix)
        return parent.isNotEmpty() && '/' !in parent
    }

    fun invalid(request: HttpServletRequest): ResponseEntity<Error> = error(400, "REQUEST_INVALID", trace(request).traceId)

    fun respond(proxy: ProxyBookCreateUseCase, accountId: Long, dto: CreateTradingBookRequest, request: HttpServletRequest): Any {
        val trace = trace(request)
        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key == null || !keyPattern.matches(key)) {
            return error(400, "IDEMPOTENCY_KEY_INVALID", trace.traceId)
        }

        val path = request.requestURI.removePrefix(request.contextPath)
        if (accountId <= 0 || path != "$prefix$accountId$suffix" || request.queryString != null ||
            request.getHeaders("Content-Type").toList().size != 1 || request.getHeader("Trailer") != null ||
            (request.isTrailerFieldsReady && request.trailerFields.isNotEmpty()) || dto.displayName.length !in 1..100 ||
            dto.reviewTimezone.isBlank() || '\u0000' in dto.displayName || '\u0000' in dto.reviewTimezone ||
            !Charsets.UTF_8.newEncoder().canEncode(dto.displayName) || !Charsets.UTF_8.newEncoder().canEncode(dto.reviewTimezone)) {
            return error(400, "REQUEST_INVALID", trace.traceId)
        }

        val call = proxy.execute(BookCreateProxyCommand(
            accountId, dto.displayName, dto.productFamily.name, dto.positionMode.name, dto.settlementAsset.name,
            dto.reviewTimezone, key, trace.parent, trace.state,
        ))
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
                    result is BookCreateResult.Relay -> ResponseEntity.status(result.status)
                        .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(result.body)
                    result is BookCreateResult.Failure -> failure(result.kind, trace.traceId)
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
        else -> error(502, "UPSTREAM_SERVICE_ERROR", traceId, retryable = true)
    }

    private fun error(status: Int, code: String, traceId: String, retryable: Boolean = false) =
        ResponseEntity.status(status).header("Cache-Control", "no-store")
            .body(Error(code, "요청을 처리할 수 없습니다.", traceId, retryable))

    data class Error(val code: String, val message: String, val traceId: String, val retryable: Boolean)

    private const val prefix = "/trading-accounts/"
    private const val suffix = "/books"
    private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
}
