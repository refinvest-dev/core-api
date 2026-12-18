package com.refinvest.core.tradingreview.port.outbound.importsession.validate

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface ImportValidateGateway {
    fun validate(request: Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall

    class Request(
        val sessionId: Long,
        val body: ByteArray,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
    ) {
        override fun toString() = "ImportValidateGateway.Request(redacted)"
    }
}
