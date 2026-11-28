package com.refinvest.core.tradingreview.adapter.web.ownerquery

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import jakarta.servlet.http.HttpServletRequest
import java.time.Instant
import java.util.concurrent.CancellationException
import org.springframework.http.ResponseEntity
import org.springframework.web.context.request.async.DeferredResult

object AccountListWebProxy {
    fun respond(proxy: ProxyAccountListUseCase, request: HttpServletRequest): Any {
        val trace = TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())
        if (request.method != "GET") return ResponseEntity.status(404).header("Cache-Control", "no-store").build<Void>()
        val query = try {
            AccountListQueryParser.parse(request).copy(traceParent = trace.parent, traceState = trace.state)
        } catch (_: Exception) {
            return OwnerMetadataWebProxy.error(OwnerMetadataFailure.INVALID_REQUEST, trace.traceId)
        }

        val call = proxy.execute(query)
        val deferred = DeferredResult<ResponseEntity<*>>(call.timeout.toMillis().coerceAtLeast(1))
        deferred.onTimeout {
            deferred.setResult(OwnerMetadataWebProxy.error(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, trace.traceId))
            call.cancel()
        }
        deferred.onError { call.cancel() }
        deferred.onCompletion { call.cancel() }
        call.result.whenComplete { result, failure ->
            if (failure !is CancellationException) {
                val response = if (failure != null || result == null) {
                    OwnerMetadataWebProxy.error(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, trace.traceId)
                } else when (result) {
                    is AccountListResult.Page -> ResponseEntity.ok().header("Cache-Control", "no-store").body(
                        PageResponse(result.items.map { ItemResponse(it.id, it.venue, it.displayName, it.status, it.createdAt) },
                            result.page, result.size, result.total),
                    )
                    is AccountListResult.Failure -> {
                        val kind = if (result.kind in setOf(OwnerMetadataFailure.RESOURCE_NOT_FOUND, OwnerMetadataFailure.RESOURCE_DELETED))
                            OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR else result.kind
                        OwnerMetadataWebProxy.error(kind, trace.traceId)
                    }
                }
                deferred.setResult(response)
            }
        }
        return deferred
    }

    data class PageResponse(val items: List<ItemResponse>, val page: Int, val size: Int, val total: Long)
    data class ItemResponse(val id: String, val venue: String, val displayName: String, val status: String, val createdAt: Instant)
}
