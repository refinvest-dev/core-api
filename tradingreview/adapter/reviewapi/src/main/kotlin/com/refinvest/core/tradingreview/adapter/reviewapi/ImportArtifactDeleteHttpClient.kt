package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.outbound.importsession.deleteartifact.ImportArtifactDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class ImportArtifactDeleteHttpClient(options: OwnerMetadataHttpOptions) : ImportArtifactDeleteGateway, AutoCloseable {
    private val transport = SubtreeDeleteHttpTransport(options, DeletionSubtree.RAW_ARTIFACT)

    override fun delete(request: ImportArtifactDeleteGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): SubtreeDeleteCall =
        transport.delete(request.artifactId, request.idempotencyKey, request.traceParent, request.traceState, delegation, budget)

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
