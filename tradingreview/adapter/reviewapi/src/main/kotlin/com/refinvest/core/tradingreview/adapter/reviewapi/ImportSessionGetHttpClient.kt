package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.importsession.get.ImportSessionGetGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class ImportSessionGetHttpClient(options: OwnerMetadataHttpOptions) : ImportSessionGetGateway, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<ImportSessionRelayResult>(options, ImportSessionRelayResult::Failure)
    private val decoder = ImportSessionGetResponseDecoder()

    override fun get(request: ImportSessionGetGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall {
        if (request.sessionId <= 0) {
            return ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val call = transport.read(
            "/internal/trading-review/v1/import-sessions/${request.sessionId}", request.traceParent, request.traceState,
            delegation, budget, ImportSessionProjectionValidator.MAX_BYTES.toLong(), decoder::checkHeaders,
        ) { status, body, trace, cancelled -> decoder.decode(status, body, trace, request.sessionId, cancelled) }
        return ImportSessionRelayCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
