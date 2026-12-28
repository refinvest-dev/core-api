package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpOptions
import com.refinvest.core.tradingreview.adapter.reviewapi.StagedRelayTransport
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.list.LedgerRevisionListGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.nio.file.Path
import java.time.Duration

/** [directory] belongs to this client alone. */
class LedgerRevisionListHttpClient(
    options: OwnerMetadataHttpOptions,
    directory: Path,
    totalStagingBytes: Long,
    pageBytes: Int,
) : LedgerRevisionListGateway, AutoCloseable {
    private val decoder = LedgerRevisionPageDecoder(pageBytes)
    private val transport = StagedRelayTransport(options, directory, totalStagingBytes, pageBytes)

    override fun list(
        request: LedgerRevisionListGateway.Request, delegation: OwnerQueryDelegation, timeout: Duration,
    ): StagedRelayCall {
        val query = LedgerRevisionPageDecoder.Request(request.bookId, request.page, request.size)
        val target = "/internal/trading-review/v1/books/${query.bookId}/ledger-revisions?page=${query.page}&size=${query.size}"
        val call = transport.call(target, delegation, timeout, request.traceParent, request.traceState) { source, cancelled ->
            decoder.validate(source, query, cancelled)
        }
        return StagedRelayCall(timeout, call::send, call::cancel)
    }

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
