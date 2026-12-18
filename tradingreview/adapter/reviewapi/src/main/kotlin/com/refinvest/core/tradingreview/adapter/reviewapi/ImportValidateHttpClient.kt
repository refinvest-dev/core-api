package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.importsession.validate.ImportValidateGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.net.http.HttpRequest.BodyPublishers
import java.time.Duration

// One HTTPS POST per call. The body publisher can be subscribed to only once, so a transport retry cannot resend it.
class ImportValidateHttpClient(options: OwnerMetadataHttpOptions) : ImportValidateGateway, AutoCloseable {
    init {
        // The JDK client resends non-idempotent methods only when this property is true; refuse to run if it is set.
        val retry = System.getProperty("jdk.httpclient.enableAllMethodRetry")
        require(retry != "" && !retry.equals("true", ignoreCase = true)) { "Automatic write retries are disabled for validation" }
    }

    private val transport = OwnerQueryHttpTransport<ImportSessionRelayResult>(options, ImportSessionRelayResult::Failure)
    private val decoder = ImportValidateResponseDecoder()

    override fun validate(request: ImportValidateGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall {
        if (request.sessionId <= 0 || request.body.size !in 2..MAX_BODY_BYTES || !keyPattern.matches(request.idempotencyKey)) {
            return ImportSessionRelayCall.completed(ImportSessionRelayResult.Failure(OwnerMetadataFailure.INVALID_REQUEST))
        }

        val publisher = BodyPublishers.fromPublisher(singleUseOwnerWriteBody(request.body), request.body.size.toLong())
        val call = transport.read(
            "/internal/trading-review/v1/import-sessions/${request.sessionId}/validation", request.traceParent, request.traceState,
            delegation, budget, ImportValidateResponseDecoder.MAX_BYTES.toLong(), decoder::checkHeaders,
            write = { builder ->
                builder.header("Idempotency-Key", request.idempotencyKey)
                    .header("Content-Type", "application/json").POST(publisher)
            },
        ) { status, body, trace, cancelled -> decoder.decode(status, body, trace, request.sessionId, cancelled) }
        return ImportSessionRelayCall(call.result, call.timeout, call.cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    companion object {
        // Go reads at most 64 KiB (one full version set; the stored pin is at most 32 KiB).
        const val MAX_BODY_BYTES = 64 * 1024
        private val keyPattern = Regex("[A-Za-z0-9._~-]{1,128}")
    }
}
