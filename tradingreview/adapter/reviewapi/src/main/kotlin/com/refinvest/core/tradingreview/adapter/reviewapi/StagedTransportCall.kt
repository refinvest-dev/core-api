package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelaySink
import java.io.InputStream
import java.net.http.HttpResponse
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal class StagedTransportCall(
    private val relay: (StagedRelayExchange, StagedRelaySink) -> OwnerMetadataFailure?,
) {
    private val once = AtomicBoolean()
    private val exchange = StagedRelayExchange()

    /** Runs on the caller's I/O thread. A returned failure precedes any downstream commit. */
    fun send(sink: StagedRelaySink): OwnerMetadataFailure? {
        check(once.compareAndSet(false, true))
        return relay(exchange, sink)
    }

    fun cancel() = exchange.stop(StagedRelayExchange.Stop.CANCELLED)
}

internal class StagedRelayExchange {
    enum class Stop { CANCELLED, DEADLINE, SHUTDOWN }

    private val reason = AtomicReference<Stop?>()
    private val upstream = AtomicReference<CompletableFuture<HttpResponse<InputStream>>?>()
    private val downstream = AtomicReference<StagedRelaySink?>()

    val stopped: Stop? get() = reason.get()

    fun attach(request: CompletableFuture<HttpResponse<InputStream>>) {
        upstream.set(request)
        if (stopped != null) cancelUpstream()
    }

    fun finishReceive() { upstream.set(null) }

    fun prepareSend(sink: StagedRelaySink) {
        downstream.set(sink)
        requireActive()
    }

    fun abortSend() { downstream.getAndSet(null)?.let { runCatching { it.abort() } } }

    fun finishSend() { downstream.set(null) }

    fun stop(stop: Stop) {
        if (!reason.compareAndSet(null, stop)) return
        cancelUpstream()
        abortSend()
    }

    fun requireActive() {
        if (stopped != null) throw CancellationException("Staged relay stopped")
    }

    private fun cancelUpstream() {
        val request = upstream.get() ?: return
        request.cancel(true)
        // ofInputStream completes at headers. Cancellation of a completed future
        // won't stop the body subscription, so close the returned stream as well.
        runCatching { request.getNow(null)?.body()?.close() }
    }
}
