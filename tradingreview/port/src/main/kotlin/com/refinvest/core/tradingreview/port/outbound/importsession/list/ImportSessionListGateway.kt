package com.refinvest.core.tradingreview.port.outbound.importsession.list

import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface ImportSessionListGateway {
    fun list(request: Request, delegation: OwnerQueryDelegation, timeout: Duration): StagedRelayCall

    data class Request(val bookId: Long, val page: Int, val size: Int, val traceParent: String?, val traceState: String?)
}
