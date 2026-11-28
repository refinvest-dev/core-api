package com.refinvest.core.tradingreview.port.outbound.ownerquery

import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall
import java.time.Duration

fun interface AccountListReader {
    fun read(query: Request, delegation: OwnerQueryDelegation, budget: Duration): AccountListCall

    data class Request(val page: Int, val size: Int, val traceParent: String?, val traceState: String?)
}
