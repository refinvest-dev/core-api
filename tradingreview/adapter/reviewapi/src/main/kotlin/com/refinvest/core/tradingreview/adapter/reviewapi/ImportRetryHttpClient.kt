package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.importsession.retry.ImportRetryGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.net.http.HttpRequest.BodyPublishers
import java.time.Duration

// One HTTPS POST without a body per call. The user's explicit retry is never repeated by the transport.
class ImportRetryHttpClient(options: OwnerMetadataHttpOptions) : ImportRetryGateway, AutoCloseable {
    init {
        // The JDK client resends non-idempotent methods only when this property is true; refuse to run if it is set.
        val retry = System.getProperty("jdk.httpclient.enableAllMethodRetry")
        require(retry != "" && !retry.equals("true", ignoreCase = true)) { "Automatic write retries are disabled for Import retry" }
    }

    private val transport = OwnerQueryHttpTransport<ImportSessionRelayResult>(options, ImportSessionRelayResult::Failure)
    private val decoder = ImportRetryResponseDecoder()

    override fun retry(request: ImportRetryGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall {
        if (request.sessionId <= 0 || !keyPattern.matches(request.idempotencyKey)) {
            return ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val call = transport.read(
            "/internal/trading-review/v1/import-sessions/${request.sessionId}/retry", request.traceParent, request.traceState,
            delegation, budget, ImportRetryResponseDecoder.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder -> builder.header("Idempotency-Key", request.idempotencyKey).POST(BodyPublishers.noBody()) },
        ) { status, body, trace, cancelled -> decoder.decode(status, body, trace, request.sessionId, cancelled) }
        return ImportSessionRelayCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    private companion object {
        val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
    }
}
