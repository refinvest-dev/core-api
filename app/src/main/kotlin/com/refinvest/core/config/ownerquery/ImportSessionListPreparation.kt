package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueImportSessionListDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportSessionListHttpClient
import com.refinvest.core.tradingreview.application.importsession.list.ProxyImportSessionListService
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

internal class PreparedImportSessionList(
    snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, staging: RelayStaging,
) {
    private val issuer = IssueImportSessionListDelegationService(member, snapshot.signer, clock)
    private val delegation = OwnerQueryDelegationIssuer {
        try {
            val issued = issuer.execute()
            OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
        } catch (_: DelegationSigningException) {
            throw OwnerQueryDelegationUnavailable()
        }
    }
    private val client = ImportSessionListHttpClient(snapshot.clientOptions, staging.directory, staging.totalBytes, staging.pageBytes)
    val proxy = ProxyImportSessionListService(delegation, client, snapshot.requestTimeout, clock)

    fun close(timeout: Duration) = client.close(timeout)
}
