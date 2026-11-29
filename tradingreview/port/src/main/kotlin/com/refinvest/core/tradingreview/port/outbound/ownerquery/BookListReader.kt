package com.refinvest.core.tradingreview.port.outbound.ownerquery

import com.refinvest.core.tradingreview.port.common.ownerquery.BookListCall
import java.time.Duration

fun interface BookListReader {
    fun read(query: Request, delegation: OwnerQueryDelegation, budget: Duration): BookListCall

    data class Request(val accountId: Long, val page: Int, val size: Int, val traceParent: String?, val traceState: String?)
}
