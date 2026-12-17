package com.refinvest.core.tradingreview.port.outbound.importsession.deleteartifact

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface ImportArtifactDeleteGateway {
    fun delete(request: Request, delegation: OwnerQueryDelegation, budget: Duration): SubtreeDeleteCall

    class Request(
        val artifactId: Long,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
    ) {
        override fun toString() = "ImportArtifactDeleteGateway.Request(redacted)"
    }
}
