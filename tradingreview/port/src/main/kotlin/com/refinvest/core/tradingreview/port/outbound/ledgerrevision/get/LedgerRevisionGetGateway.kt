package com.refinvest.core.tradingreview.port.outbound.ledgerrevision.get

import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface LedgerRevisionGetGateway {
    fun get(request: Request, delegation: OwnerQueryDelegation, timeout: Duration): LedgerRevisionRelayCall

    data class Request(val ledgerRevisionId: String, val traceParent: String?, val traceState: String?)
}
