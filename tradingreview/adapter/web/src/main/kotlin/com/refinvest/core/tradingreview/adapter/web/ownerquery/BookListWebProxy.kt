package com.refinvest.core.tradingreview.adapter.web.ownerquery

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import jakarta.servlet.http.HttpServletRequest
import java.time.Instant
import java.util.concurrent.CancellationException
import org.springframework.http.ResponseEntity
import org.springframework.web.context.request.async.DeferredResult

object BookListWebProxy {
    fun respond(proxy: ProxyBookListUseCase, request: HttpServletRequest): Any {
        val trace = TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())
        if (request.method != "GET") return ResponseEntity.status(404).header("Cache-Control", "no-store").build<Void>()
        val query = try {
            BookListQueryParser.parse(request).copy(traceParent = trace.parent, traceState = trace.state)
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
                    is BookListResult.Page -> ResponseEntity.ok().header("Cache-Control", "no-store").body(
                        PageResponse(
                            result.items.map { item ->
                                ItemResponse(
                                    item.id, item.tradingAccountId, item.venue, item.productFamily,
                                    item.positionMode, item.settlementAsset, item.reviewTimezone,
                                    item.status, item.createdAt,
                                )
                            },
                            result.page, result.size, result.total,
                        ),
                    )
                    is BookListResult.Failure -> OwnerMetadataWebProxy.error(result.kind, trace.traceId)
                }
                deferred.setResult(response)
            }
        }
        return deferred
    }

    data class PageResponse(val items: List<ItemResponse>, val page: Int, val size: Int, val total: Long)
    data class ItemResponse(
        val id: String, val tradingAccountId: String, val venue: String,
        val productFamily: String, val positionMode: String, val settlementAsset: String,
        val reviewTimezone: String, val status: String, val createdAt: Instant,
    )
}
