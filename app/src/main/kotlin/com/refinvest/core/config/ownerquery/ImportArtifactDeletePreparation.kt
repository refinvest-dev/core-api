package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueImportArtifactDeleteDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportArtifactDeleteHttpClient
import com.refinvest.core.tradingreview.application.importsession.deleteartifact.ProxyImportArtifactDeleteService
import com.refinvest.core.tradingreview.port.inbound.importsession.deleteartifact.ProxyImportArtifactDeleteUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

class PreparedImportArtifactDelete internal constructor(
    val proxy: ProxyImportArtifactDeleteUseCase,
    private val client: ImportArtifactDeleteHttpClient,
) : AutoCloseable {
    override fun close() = client.close()
    fun close(timeout: Duration) = client.close(timeout)
    override fun toString() = "PreparedImportArtifactDelete(redacted)"
}

object ImportArtifactDeletePreparation {
    internal fun fromSnapshot(
        snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, budget: PreparationBudget,
    ): PreparedImportArtifactDelete {
        // The dedicated IMPORT_ARTIFACT_DELETE profile is the only delegation this operation can use.
        val issuer = IssueImportArtifactDeleteDelegationService(member, snapshot.signer, clock)
        val delegation = OwnerQueryDelegationIssuer {
            try {
                val issued = issuer.execute()
                OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
            } catch (_: DelegationSigningException) {
                throw OwnerQueryDelegationUnavailable()
            }
        }

        budget.check()
        val client = ImportArtifactDeleteHttpClient(snapshot.clientOptions)
        try {
            val proxy = ProxyImportArtifactDeleteService(delegation, client, snapshot.requestTimeout, clock)
            budget.check()
            return PreparedImportArtifactDelete(proxy, client)
        } catch (failure: Exception) {
            client.close()
            throw failure
        }
    }
}
