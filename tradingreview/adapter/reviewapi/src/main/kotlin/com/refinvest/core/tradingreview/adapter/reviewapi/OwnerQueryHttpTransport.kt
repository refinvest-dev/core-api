package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionException
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.springframework.transaction.support.TransactionSynchronizationManager

internal class OwnerQueryHttpTransport<T : Any>(
    options: OwnerMetadataHttpOptions,
    private val failure: (OwnerMetadataFailure) -> T,
) : AutoCloseable {
    private val requests = OwnerQueryHttpRequests(options)
    private val shutdownBudget = options.shutdownTimeout
    private val slots = Semaphore(options.maxInFlight)
    private val closed = AtomicBoolean()
    private val active = ConcurrentHashMap<CompletableFuture<T>, Pending>()
    private val timer = ScheduledThreadPoolExecutor(1) { task ->
        Thread(task, "owner-query-deadline").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private val client = ownerQueryHttpClient(options)

    fun read(
        path: String,
        traceParent: String?,
        traceState: String?,
        delegation: OwnerQueryDelegation,
        budget: Duration,
        bodyLimit: Long,
        checkHeaders: (HttpResponse.ResponseInfo) -> Unit,
        write: ((HttpRequest.Builder) -> Unit)? = null,
        decode: (Int, ByteArray, String, () -> Boolean) -> T,
    ): OwnerQueryHttpCall<T> {
        val started = System.nanoTime()
        if (closed.get() || TransactionSynchronizationManager.isActualTransactionActive()) {
            return completed(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)
        }

        if (budget <= Duration.ZERO || budget > Duration.ofSeconds(60) || bodyLimit !in 1..(2L shl 20)) {
            return completed(OwnerMetadataFailure.INVALID_REQUEST)
        }

        val request = try {
            requests.build(path, traceParent, traceState, delegation, budget, write)
        } catch (_: Exception) {
            return completed(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        }

        val remaining = budget.minusNanos((System.nanoTime() - started).coerceAtLeast(0))
        if (remaining <= Duration.ZERO) return completed(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)
        if (!slots.tryAcquire()) return completed(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE)

        val result = CompletableFuture<T>()
        val pending = Pending()
        active[result] = pending
        result.whenComplete { _, _ -> if (result.isCancelled) finish(result, pending, cancelled = true) }

        try {
            if (closed.get()) {
                finish(result, pending, failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
            } else {
                val deadline = timer.schedule(
                    { finish(result, pending, failure(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED)) },
                    remaining.toNanos(),
                    TimeUnit.NANOSECONDS,
                )
                pending.deadline.set(deadline)
                if (pending.finished.get()) deadline.cancel(false)

                if (!pending.finished.get()) {
                    val network = client.sendAsync(request.first) { info ->
                        try {
                            checkHeaders(info)
                            HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(), bodyLimit)
                        } catch (_: Exception) {
                            RejectedOwnerResponseBody()
                        }
                    }
                    pending.network.set(network)
                    if (pending.finished.get()) network.cancel(true)

                    network.whenComplete { response, error ->
                        if (pending.finished.get()) return@whenComplete

                        val outcome = if (error != null) {
                            val cause = if (error is CompletionException) error.cause else error
                            val kind = if (cause is HttpTimeoutException) {
                                OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED
                            } else {
                                OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR
                            }
                            failure(kind)
                        } else {
                            decode(response.statusCode(), response.body(), request.second) { pending.finished.get() }
                        }
                        finish(result, pending, outcome)
                    }
                }
            }
        } catch (_: Exception) {
            finish(result, pending, failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
        }

        return OwnerQueryHttpCall(result, remaining) { finish(result, pending, cancelled = true) }
    }

    override fun close() = close(shutdownBudget)

    fun close(timeout: Duration) {
        require(timeout >= Duration.ZERO && timeout <= Duration.ofSeconds(60)) { "Invalid owner metadata shutdown budget" }
        val started = System.nanoTime()
        fun remaining() = (timeout.toNanos() - (System.nanoTime() - started).coerceAtLeast(0)).coerceAtLeast(0)
        if (!closed.compareAndSet(false, true)) return
        active.forEach { (result, pending) ->
            finish(result, pending, failure(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE))
        }

        client.shutdownNow()
        timer.shutdownNow()
        val clientDone = client.awaitTermination(Duration.ofNanos(remaining()))
        val timerDone = timer.awaitTermination(remaining(), TimeUnit.NANOSECONDS)
        check(clientDone && timerDone) {
            "Owner metadata client did not terminate"
        }
    }

    private fun completed(kind: OwnerMetadataFailure) =
        OwnerQueryHttpCall(CompletableFuture.completedFuture(failure(kind)), Duration.ofMillis(1)) {}

    // Release logical ownership before making completion visible to a waiting caller.
    private fun finish(
        result: CompletableFuture<T>,
        pending: Pending,
        outcome: T? = null,
        cancelled: Boolean = false,
    ) {
        if (!pending.finished.compareAndSet(false, true)) return

        pending.deadline.get()?.cancel(false)
        pending.network.get()?.takeIf { !it.isDone }?.cancel(true)
        active.remove(result)
        slots.release()

        if (cancelled) result.cancel(true) else result.complete(requireNotNull(outcome))
    }

    private class Pending {
        val finished = AtomicBoolean()
        val network = AtomicReference<CompletableFuture<HttpResponse<ByteArray>>?>()
        val deadline = AtomicReference<ScheduledFuture<*>?>()
    }
}


internal class OwnerQueryHttpCall<T>(val result: CompletionStage<T>, val timeout: Duration, val cancel: () -> Unit)
