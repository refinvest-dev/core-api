package com.refinvest.core.tradingreview.port.outbound.ledgerrevision.list

import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface LedgerRevisionListGateway {
    fun list(request: Request, delegation: OwnerQueryDelegation, timeout: Duration): StagedRelayCall

    data class Request(val bookId: Long, val page: Int, val size: Int, val traceParent: String?, val traceState: String?)
}
