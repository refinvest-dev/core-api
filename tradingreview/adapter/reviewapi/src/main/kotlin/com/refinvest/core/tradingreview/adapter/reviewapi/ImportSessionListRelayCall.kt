package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import java.io.InputStream
import java.io.OutputStream
import java.net.http.HttpResponse
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal interface ImportSessionListRelaySink {
    /** Commits validated headers and returns the stream owned by this send. */
    fun begin(status: Int, length: Long): OutputStream

    /** Interrupts a blocked send and prevents a later begin. Called from another thread. */
    fun abort()
}

internal class ImportSessionListRelayCall(
    private val relay: (ImportSessionListRelayExchange, ImportSessionListRelaySink) -> OwnerMetadataFailure?,
) {
    private val once = AtomicBoolean()
    private val exchange = ImportSessionListRelayExchange()

    /** Runs on the caller's I/O thread. A returned failure precedes any downstream commit. */
    fun send(sink: ImportSessionListRelaySink): OwnerMetadataFailure? {
        check(once.compareAndSet(false, true))
        return relay(exchange, sink)
    }

    fun cancel() = exchange.stop(ImportSessionListRelayExchange.Stop.CANCELLED)
}

internal class ImportSessionListRelayExchange {
    enum class Stop { CANCELLED, DEADLINE, SHUTDOWN }

    private val reason = AtomicReference<Stop?>()
    private val upstream = AtomicReference<CompletableFuture<HttpResponse<InputStream>>?>()
    private val downstream = AtomicReference<ImportSessionListRelaySink?>()

    val stopped: Stop? get() = reason.get()

    fun attach(request: CompletableFuture<HttpResponse<InputStream>>) {
        upstream.set(request)
        if (stopped != null) cancelUpstream()
    }

    fun finishReceive() { upstream.set(null) }

    fun prepareSend(sink: ImportSessionListRelaySink) {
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
        if (stopped != null) throw CancellationException("ImportSession list relay stopped")
    }

    private fun cancelUpstream() {
        val request = upstream.get() ?: return
        request.cancel(true)
        // ofInputStream completes at headers. Cancellation of a completed future
        // won't stop the body subscription, so close the returned stream as well.
        runCatching { request.getNow(null)?.body()?.close() }
    }
}
