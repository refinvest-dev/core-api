package com.refinvest.core.tradingreview.port.outbound.importsession.upload

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.Flow

fun interface ImportArtifactUploadGateway {
    fun upload(request: Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall

    class Request(
        val sessionId: Long,
        val contentType: String,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
        val body: Flow.Publisher<ByteBuffer>,
    ) {
        override fun toString() = "ImportArtifactUploadGateway.Request(redacted)"
    }
}
