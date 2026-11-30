package com.refinvest.core.tradingreview.port.outbound.book.create

import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface BookCreateGateway {
    fun create(request: Request, delegation: OwnerQueryDelegation, budget: Duration): BookCreateCall

    class Request(
        val accountId: Long,
        val displayName: String,
        val productFamily: String,
        val positionMode: String,
        val settlementAsset: String,
        val reviewTimezone: String,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
    ) {
        override fun toString() = "BookCreateGateway.Request(redacted)"
    }
}
