package com.refinvest.core.tradingreview.port.outbound.importsession.get

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface ImportSessionGetGateway {
    fun get(request: Request, delegation: OwnerQueryDelegation, budget: Duration): ImportSessionRelayCall

    class Request(val sessionId: Long, val traceParent: String?, val traceState: String?) {
        override fun toString() = "ImportSessionGetGateway.Request(redacted)"
    }
}
