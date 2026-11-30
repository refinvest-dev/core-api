package com.refinvest.core.tradingreview.port.outbound.account.create

import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateCall
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface AccountCreateGateway {
    fun create(request: Request, delegation: OwnerQueryDelegation, budget: Duration): AccountCreateCall

    class Request(
        val venue: String,
        val displayName: String,
        val idempotencyKey: String,
        val traceParent: String?,
        val traceState: String?,
    ) {
        override fun toString() = "AccountCreateGateway.Request(redacted)"
    }
}
