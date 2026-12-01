package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.importsession.create.ImportCreateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.net.http.HttpRequest.BodyPublishers
import java.time.Duration

class ImportCreateHttpClient(options: OwnerMetadataHttpOptions) : ImportCreateGateway, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<ImportSessionRelayResult>(options, ImportSessionRelayResult::Failure)
    private val decoder = ImportCreateResponseDecoder()

    override fun create(request: ImportCreateGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall {
        if (request.bookId <= 0 || request.body.size !in 1..8192 || !keyPattern.matches(request.idempotencyKey)) {
            return ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val publisher = BodyPublishers.fromPublisher(singleUseOwnerWriteBody(request.body), request.body.size.toLong())
        val call = transport.read(
            "/internal/trading-review/v1/books/${request.bookId}/imports", request.traceParent, request.traceState,
            delegation, budget, ImportCreateResponseDecoder.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder ->
                builder.header("Idempotency-Key", request.idempotencyKey)
                    .header("Content-Type", "application/json").POST(publisher)
            },
        ) { status, body, trace, cancelled -> decoder.decode(status, body, trace, request.bookId, cancelled) }
        return ImportSessionRelayCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    private companion object {
        val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
    }
}
