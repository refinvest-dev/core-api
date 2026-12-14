package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.outbound.book.delete.BookDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class BookDeleteHttpClient(options: OwnerMetadataHttpOptions) : BookDeleteGateway, AutoCloseable {
    private val transport = SubtreeDeleteHttpTransport(options, DeletionSubtree.BOOK)

    override fun delete(request: BookDeleteGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): SubtreeDeleteCall =
        transport.delete(request.bookId, request.idempotencyKey, request.traceParent, request.traceState, delegation, budget)

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
