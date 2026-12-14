package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueAccountDeleteDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.AccountDeleteHttpClient
import com.refinvest.core.tradingreview.application.account.delete.ProxyAccountDeleteService
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class PreparedAccountDelete internal constructor(
    val proxy: ProxyAccountDeleteUseCase,
    private val client: AccountDeleteHttpClient,
) : AutoCloseable {
    override fun close() = client.close()
    fun close(timeout: Duration) = client.close(timeout)
    override fun toString() = "PreparedAccountDelete(redacted)"
}

object AccountDeletePreparation {
    internal fun fromSnapshot(
        snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, budget: PreparationBudget,
    ): PreparedAccountDelete {
        val issuer = IssueAccountDeleteDelegationService(member, snapshot.signer, clock)
        val delegation = OwnerQueryDelegationIssuer {
            try {
                val issued = issuer.execute()
                OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
            } catch (_: DelegationSigningException) {
                throw OwnerQueryDelegationUnavailable()
            }
        }

        budget.check()
        val client = AccountDeleteHttpClient(snapshot.clientOptions)
        try {
            val proxy = ProxyAccountDeleteService(delegation, client, snapshot.requestTimeout, clock)
            budget.check()
            return PreparedAccountDelete(proxy, client)
        } catch (failure: Exception) {
            client.close()
            throw failure
        }
    }
}
