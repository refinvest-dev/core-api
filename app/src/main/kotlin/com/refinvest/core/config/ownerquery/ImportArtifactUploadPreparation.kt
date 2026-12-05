package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueImportArtifactUploadDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportArtifactUploadHttpClient
import com.refinvest.core.tradingreview.application.importsession.upload.ProxyImportArtifactUploadService
import com.refinvest.core.tradingreview.port.inbound.importsession.upload.ProxyImportArtifactUploadUseCase
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

internal class PreparedImportArtifactUpload(
    val proxy: ProxyImportArtifactUploadUseCase,
    private val client: ImportArtifactUploadHttpClient,
) {
    fun close(timeout: Duration) = client.close(timeout)
}

internal fun prepareImportArtifactUpload(
    snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, budget: PreparationBudget,
): PreparedImportArtifactUpload {
    budget.check()
    val issuer = IssueImportArtifactUploadDelegationService(member, snapshot.signer, clock)
    val delegation = OwnerQueryDelegationIssuer {
        try {
            val issued = issuer.execute()
            OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
        } catch (_: DelegationSigningException) {
            throw OwnerQueryDelegationUnavailable()
        }
    }
    val client = ImportArtifactUploadHttpClient(snapshot.clientOptions)
    try {
        return PreparedImportArtifactUpload(ProxyImportArtifactUploadService(delegation, client, snapshot.requestTimeout, clock), client)
    } catch (error: Exception) {
        client.close()
        throw error
    }
}
