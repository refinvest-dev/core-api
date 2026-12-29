package com.refinvest.core.tradingreview.port.outbound.importsession.retry

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface ImportRetryGateway {
    fun retry(request: Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall

    class Request(
        val sessionId: Long,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
    ) {
        override fun toString() = "ImportRetryGateway.Request(redacted)"
    }
}
