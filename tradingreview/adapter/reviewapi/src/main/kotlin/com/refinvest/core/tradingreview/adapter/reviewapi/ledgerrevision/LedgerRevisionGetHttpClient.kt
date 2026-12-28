package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpOptions
import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerQueryHttpTransport
import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerResponseFraming
import com.refinvest.core.tradingreview.adapter.reviewapi.check
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayCall
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.get.LedgerRevisionGetGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

// A body is relayed as it came or not at all; it is never cut.
class LedgerRevisionGetHttpClient(options: OwnerMetadataHttpOptions) : LedgerRevisionGetGateway, AutoCloseable {
    private val transport = OwnerQueryHttpTransport<LedgerRevisionRelayResult>(options, LedgerRevisionRelayResult::Failure)
    private val framing = OwnerResponseFraming(OwnerResponseFraming.READ_CODES, maxBytes = MAX_BYTES, successStatus = 200)

    override fun get(
        request: LedgerRevisionGetGateway.Request, delegation: OwnerQueryDelegation, timeout: Duration,
    ): LedgerRevisionRelayCall {
        val call = transport.read(
            "/internal/trading-review/v1/ledger-revisions/${request.ledgerRevisionId}", request.traceParent, request.traceState,
            delegation, timeout, MAX_BYTES.toLong(), framing::checkHeaders,
        ) { status, body, trace, cancelled -> decode(status, body, trace, request.ledgerRevisionId, cancelled) }
        return LedgerRevisionRelayCall(call.result, call.timeout, call.cancel)
    }

    internal fun decode(
        status: Int, body: ByteArray, trace: String, id: String, cancelled: () -> Boolean,
    ): LedgerRevisionRelayResult = try {
        if (status == 200) {
            require(body.size in 1..MAX_BYTES && !cancelled())
            val revision = LedgerRevisionShapes.revision.check(body) as LedgerRevisionShapes.Identity
            require(revision.id == id && !cancelled())
        } else {
            framing.validate(status, body, trace, cancelled, emptySet()) { error("Unexpected success") }
        }
        LedgerRevisionRelayResult.Relay(status, body)
    } catch (_: Exception) {
        LedgerRevisionRelayResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)

    companion object {
        /** Go shows a quality report of at most 1 MiB, and everything else of a Revision is small. */
        const val MAX_BYTES = 2 * 1024 * 1024
    }
}
