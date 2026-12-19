package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueImportSessionDeleteDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportSessionDeleteHttpClient
import com.refinvest.core.tradingreview.application.importsession.delete.ProxyImportSessionDeleteService
import com.refinvest.core.tradingreview.port.inbound.importsession.delete.ProxyImportSessionDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class PreparedImportSessionDelete internal constructor(
    val proxy: ProxyImportSessionDeleteUseCase,
    private val client: ImportSessionDeleteHttpClient,
) : AutoCloseable {
    override fun close() = client.close()
    fun close(timeout: Duration) = client.close(timeout)
    override fun toString() = "PreparedImportSessionDelete(redacted)"
}

object ImportSessionDeletePreparation {
    internal fun fromSnapshot(
        snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, budget: PreparationBudget,
    ): PreparedImportSessionDelete {
        // The dedicated IMPORT_SESSION_DELETE profile is the only delegation this operation can use.
        val issuer = IssueImportSessionDeleteDelegationService(member, snapshot.signer, clock)
        val delegation = OwnerQueryDelegationIssuer {
            try {
                val issued = issuer.execute()
                OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
            } catch (_: DelegationSigningException) {
                throw OwnerQueryDelegationUnavailable()
            }
        }

        budget.check()
        val client = ImportSessionDeleteHttpClient(snapshot.clientOptions)
        try {
            val proxy = ProxyImportSessionDeleteService(delegation, client, snapshot.requestTimeout, clock)
            budget.check()
            return PreparedImportSessionDelete(proxy, client)
        } catch (failure: Exception) {
            client.close()
            throw failure
        }
    }
}
