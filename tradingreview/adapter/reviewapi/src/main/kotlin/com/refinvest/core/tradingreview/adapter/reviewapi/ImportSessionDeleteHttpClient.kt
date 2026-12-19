package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.outbound.importsession.delete.ImportSessionDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class ImportSessionDeleteHttpClient(options: OwnerMetadataHttpOptions) : ImportSessionDeleteGateway, AutoCloseable {
    private val transport = SubtreeDeleteHttpTransport(options, DeletionSubtree.IMPORT_SESSION)

    override fun delete(request: ImportSessionDeleteGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): SubtreeDeleteCall =
        transport.delete(request.sessionId, request.idempotencyKey, request.traceParent, request.traceState, delegation, budget)

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
