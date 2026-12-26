package com.refinvest.core.tradingreview.adapter.web.ownerquery

import java.time.Duration
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletionStage
import org.springframework.http.ResponseEntity
import org.springframework.web.context.request.async.DeferredResult

/**
 * Answers when the relay completes or its budget ends, and cancels the exchange when the browser goes away.
 * [respond] gets null for a relay that completed without a result.
 */
internal fun <T : Any> deferRelay(
    result: CompletionStage<T>, timeout: Duration, cancel: () -> Unit, releaseBody: () -> Unit,
    respond: (T?) -> ResponseEntity<*>, expired: () -> ResponseEntity<*>,
): DeferredResult<ResponseEntity<*>> {
    val deferred = DeferredResult<ResponseEntity<*>>(timeout.toMillis().coerceAtLeast(1))
    deferred.onTimeout {
        val completed = runCatching { result.toCompletableFuture().getNow(null) }.getOrNull()
        deferred.setResult(completed?.let(respond) ?: expired())
        releaseBody()
        cancel()
    }
    deferred.onError {
        releaseBody()
        cancel()
    }
    deferred.onCompletion {
        releaseBody()
        cancel()
    }
    result.whenComplete { value, cause ->
        releaseBody()
        if (cause !is CancellationException) {
            deferred.setResult(respond(value))
        }
    }
    return deferred
}
