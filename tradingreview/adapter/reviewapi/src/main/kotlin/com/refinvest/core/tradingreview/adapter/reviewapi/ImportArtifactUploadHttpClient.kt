package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportArtifactUploadReadFailure
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.importsession.upload.ImportArtifactUploadGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.net.http.HttpRequest.BodyPublishers
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.Flow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class ImportArtifactUploadHttpClient(options: OwnerMetadataHttpOptions) : ImportArtifactUploadGateway, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<ImportSessionRelayResult>(options, ImportSessionRelayResult::Failure)
    private val decoder = ImportArtifactUploadResponseDecoder()

    override fun upload(
        request: ImportArtifactUploadGateway.Request, delegation: OwnerQueryDelegation, budget: Duration,
    ): ImportSessionRelayCall {
        val body = UploadBody(request.body)
        val call = transport.read(
            "/internal/trading-review/v1/import-sessions/${request.sessionId}/artifacts", request.traceParent, request.traceState,
            delegation, budget, ImportArtifactUploadResponseDecoder.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder ->
                builder.header("Idempotency-Key", request.idempotencyKey)
                    .header("Content-Type", request.contentType)
                    .expectContinue(true)
                    .POST(BodyPublishers.fromPublisher(body))
            },
        ) { status, bytes, trace, cancelled -> decoder.decode(status, bytes, trace, request.sessionId, cancelled) }

        val result = call.result.thenApply { received ->
            if (received is ImportSessionRelayResult.Failure && received.kind == OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR) {
                body.failure.get() ?: received
            } else {
                received
            }
        }
        return ImportSessionRelayCall(result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()

    fun close(timeout: Duration) = transport.close(timeout)

    // Never subscribe twice, even if the HTTP implementation attempts to resend the request.
    private class UploadBody(private val source: Flow.Publisher<ByteBuffer>) : Flow.Publisher<ByteBuffer> {
        private val subscribed = AtomicBoolean()
        val failure = AtomicReference<ImportSessionRelayResult>()

        override fun subscribe(downstream: Flow.Subscriber<in ByteBuffer>) {
            if (!subscribed.compareAndSet(false, true)) {
                BodyPublishers.ofInputStream { null }.subscribe(downstream)
                return
            }

            source.subscribe(object : Flow.Subscriber<ByteBuffer> {
                override fun onSubscribe(subscription: Flow.Subscription) = downstream.onSubscribe(subscription)
                override fun onNext(item: ByteBuffer) = downstream.onNext(item)
                override fun onComplete() = downstream.onComplete()
                override fun onError(error: Throwable) {
                    when (error) {
                        is ImportArtifactUploadReadFailure.TooLarge -> failure.set(ImportSessionRelayResult.UploadTooLarge)
                        is ImportArtifactUploadReadFailure.InvalidBody ->
                            failure.set(ImportSessionRelayResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
                    }
                    downstream.onError(error)
                }
            })
        }
    }
}
