package com.refinvest.core.tradingreview.adapter.web.deletion

import com.refinvest.core.shared.infrastructure.http.TraceContextHeaders
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import jakarta.servlet.http.HttpServletRequest
import java.util.concurrent.CancellationException
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.util.NumberUtils
import org.springframework.web.context.request.async.DeferredResult

internal object SubtreeDeleteWebProxy {
    /**
     * [legacyIdForms] keeps the numeric spellings the pre-relay Spring `Long` path conversion accepted (`007`, `+7`) and
     * relays only the canonical ID. Account and Book keep canonical-only IDs.
     */
    fun respond(
        targetId: String, collection: String, request: HttpServletRequest, legacyIdForms: Boolean = false,
        execute: (Long, String, String?, String?) -> SubtreeDeleteCall,
    ): Any {
        val trace = TraceContextHeaders.start(request.getHeaders("traceparent").toList(), request.getHeaders("tracestate").toList())
        val id = if (legacyIdForms) legacyId(targetId) else targetId.toLongOrNull()
        val path = request.requestURI.removePrefix(request.contextPath)
        val addressed = if (legacyIdForms) path.startsWith("$collection/") && ';' !in path else path == "$collection/$id"
        if (id == null || id <= 0 || (!legacyIdForms && id.toString() != targetId) || !addressed ||
            request.queryString != null || request.contentLengthLong > 0 ||
            listOf("Transfer-Encoding", "Content-Encoding", "Trailer").any { request.getHeaders(it).hasMoreElements() } ||
            (request.isTrailerFieldsReady && request.trailerFields.isNotEmpty()) ||
            (!request.protocol.startsWith("HTTP/1.") && !request.inputStream.isFinished)) {
            return error(400, "REQUEST_INVALID", trace.traceId)
        }
        val key = request.getHeaders("Idempotency-Key").toList().singleOrNull()
        if (key == null || !keyPattern.matches(key)) return error(400, "IDEMPOTENCY_KEY_INVALID", trace.traceId)

        val call = execute(id, key, trace.parent, trace.state)
        val deferred = DeferredResult<ResponseEntity<*>>(call.timeout.toMillis().coerceAtLeast(1))
        deferred.onTimeout {
            val completed = runCatching { call.result.toCompletableFuture().getNow(null) }.getOrNull()
            deferred.setResult(completed?.let { response(it, trace.traceId) }
                ?: failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, trace.traceId))
            call.cancel()
        }
        deferred.onError { call.cancel() }
        deferred.onCompletion { call.cancel() }
        call.result.whenComplete { result, cause ->
            if (cause !is CancellationException) deferred.setResult(response(result, trace.traceId))
        }
        return deferred
    }

    private fun legacyId(text: String): Long? = try {
        NumberUtils.parseNumber(text, Long::class.javaObjectType)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun response(result: SubtreeDeleteResult?, trace: String) = when (result) {
        is SubtreeDeleteResult.Relay -> ResponseEntity.status(result.status)
            .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON).body(result.body)
        is SubtreeDeleteResult.Failure -> failure(result.kind, trace)
        null -> failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, trace)
    }

    private fun failure(kind: OwnerMetadataFailure, trace: String) = when (kind) {
        OwnerMetadataFailure.INVALID_REQUEST -> error(400, "REQUEST_INVALID", trace)
        OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE -> error(503, "TRADING_REVIEW_UNAVAILABLE", trace)
        OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED -> error(504, "REQUEST_DEADLINE_EXCEEDED", trace)
        else -> error(502, "UPSTREAM_SERVICE_ERROR", trace)
    }

    private fun error(status: Int, code: String, trace: String) = ResponseEntity.status(status)
        .header("Cache-Control", "no-store").contentType(MediaType.APPLICATION_JSON)
        .body(Error(code, "요청을 처리할 수 없습니다.", trace, status in 502..504))

    data class Error(val code: String, val message: String, val traceId: String, val retryable: Boolean)

    private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
}
