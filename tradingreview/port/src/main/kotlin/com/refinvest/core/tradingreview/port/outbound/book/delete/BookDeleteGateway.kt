package com.refinvest.core.tradingreview.port.outbound.book.delete

import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface BookDeleteGateway {
    fun delete(request: Request, delegation: OwnerQueryDelegation, budget: Duration): BookDeleteCall

    class Request(
        val bookId: Long,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
    ) {
        override fun toString() = "BookDeleteGateway.Request(redacted)"
    }
}
