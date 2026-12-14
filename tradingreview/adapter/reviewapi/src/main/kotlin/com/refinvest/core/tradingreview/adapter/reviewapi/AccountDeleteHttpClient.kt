package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.outbound.account.delete.AccountDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

class AccountDeleteHttpClient(options: OwnerMetadataHttpOptions) : AccountDeleteGateway, AutoCloseable {
    private val transport = SubtreeDeleteHttpTransport(options, DeletionSubtree.ACCOUNT)

    override fun delete(request: AccountDeleteGateway.Request, delegation: OwnerQueryDelegation, budget: Duration): SubtreeDeleteCall =
        transport.delete(request.accountId, request.idempotencyKey, request.traceParent, request.traceState, delegation, budget)

    override fun close() = transport.close()
    fun close(timeout: Duration) = transport.close(timeout)
}
