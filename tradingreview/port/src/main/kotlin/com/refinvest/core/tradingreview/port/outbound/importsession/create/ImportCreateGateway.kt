package com.refinvest.core.tradingreview.port.outbound.importsession.create

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface ImportCreateGateway {
    fun create(request: Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall

    class Request(
        val bookId: Long,
        val body: ByteArray,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
    ) {
        override fun toString() = "ImportCreateGateway.Request(redacted)"
    }
}
