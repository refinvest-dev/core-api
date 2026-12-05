package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.port.common.importsession.ImportArtifactUploadReadFailure
import jakarta.servlet.ReadListener
import jakarta.servlet.ServletInputStream
import jakarta.servlet.http.HttpServletRequest
import java.nio.ByteBuffer
import java.util.concurrent.Flow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

// Demand controls servlet reads. No upload bytes are read until async mode and subscription are both active.
internal class ServletUploadBody(private val request: HttpServletRequest) : Flow.Publisher<ByteBuffer>, ReadListener {
    private val subscription = AtomicReference<Flow.Subscriber<in ByteBuffer>>()
    private val listenerRegistered = AtomicBoolean()
    private val stopped = AtomicBoolean()
    private val demand = AtomicLong()
    private val draining = AtomicInteger()
    private val failure = AtomicReference<Throwable>()
    @Volatile private var async = false
    @Volatile private var subscribed = false
    @Volatile private var input: ServletInputStream? = null
    private var bytesRead = 0L

    override fun subscribe(subscriber: Flow.Subscriber<in ByteBuffer>) {
        if (!subscription.compareAndSet(null, subscriber)) {
            subscriber.onSubscribe(object : Flow.Subscription {
                override fun request(n: Long) = Unit
                override fun cancel() = Unit
            })
            subscriber.onError(IllegalStateException("Upload body already subscribed"))
            return
        }
        subscriber.onSubscribe(object : Flow.Subscription {
            override fun request(n: Long) {
                if (n <= 0) {
                    fail(IllegalArgumentException("Nonpositive upload demand"))
                    return
                }
                demand.updateAndGet { if (n > Long.MAX_VALUE - it) Long.MAX_VALUE else it + n }
                drain()
            }

            override fun cancel() = stop()
        })
        subscribed = true
        registerListener()
        drain()
    }

    fun start() {
        async = true
        registerListener()
    }

    fun stop() {
        stopped.set(true)
    }

    private fun registerListener() {
        if (!async || !subscribed || stopped.get() || !listenerRegistered.compareAndSet(false, true)) return
        try {
            val stream = request.inputStream
            stream.setReadListener(this)
            input = stream
            drain()
        } catch (_: Exception) {
            fail(ImportArtifactUploadReadFailure.InvalidBody())
        }
    }

    override fun onDataAvailable() = drain()

    override fun onAllDataRead() = drain()

    override fun onError(error: Throwable) = fail(ImportArtifactUploadReadFailure.InvalidBody())

    private fun fail(error: Throwable) {
        failure.compareAndSet(null, error)
        drain()
    }

    private fun drain() {
        if (!subscribed || stopped.get() || draining.getAndIncrement() != 0) return
        var signals = 1
        do {
            try {
                val subscriber = requireNotNull(subscription.get())
                failure.get()?.let { error ->
                    if (stopped.compareAndSet(false, true)) subscriber.onError(error)
                }
                input?.let { readReady(it, subscriber) }
            } catch (error: Exception) {
                if (stopped.compareAndSet(false, true)) {
                    subscription.get()?.onError(
                        if (error is ImportArtifactUploadReadFailure.TooLarge) error else ImportArtifactUploadReadFailure.InvalidBody(),
                    )
                }
            }
            signals = draining.addAndGet(-signals)
        } while (signals != 0)
    }

    private fun readReady(stream: ServletInputStream, subscriber: Flow.Subscriber<in ByteBuffer>) {
        while (!stopped.get() && failure.get() == null) {
            if (stream.isFinished) {
                val declaredLength = request.contentLengthLong
                if ((declaredLength >= 0 && bytesRead != declaredLength) ||
                    (request.isTrailerFieldsReady && request.trailerFields.isNotEmpty())) {
                    throw ImportArtifactUploadReadFailure.InvalidBody()
                }
                if (stopped.compareAndSet(false, true)) subscriber.onComplete()
                return
            }
            if (demand.get() == 0L || !stream.isReady) return

            val remaining = MAX_BYTES - bytesRead
            val chunk = ByteArray(minOf(16 * 1024L, remaining + 1).toInt())
            val count = stream.read(chunk)
            if (count <= 0) return
            if (count > remaining) throw ImportArtifactUploadReadFailure.TooLarge()
            bytesRead += count
            demand.decrementAndGet()
            if (!stopped.get()) subscriber.onNext(ByteBuffer.wrap(chunk, 0, count))
        }
    }

    companion object {
        const val MAX_BYTES = 50 * 1024 * 1024 + 64 * 1024L
    }
}
