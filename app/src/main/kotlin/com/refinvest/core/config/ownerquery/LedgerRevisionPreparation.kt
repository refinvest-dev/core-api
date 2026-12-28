package com.refinvest.core.config.ownerquery

import com.refinvest.core.auth.application.delegation.IssueLedgerDelegationService
import com.refinvest.core.auth.port.outbound.delegation.DelegationSigningException
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionGetHttpClient
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionListHttpClient
import com.refinvest.core.tradingreview.application.ledgerrevision.get.ProxyLedgerRevisionGetService
import com.refinvest.core.tradingreview.application.ledgerrevision.list.ProxyLedgerRevisionListService
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationIssuer
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegationUnavailable
import java.time.Clock
import java.time.Duration

// Each read is prepared on its own, with the issuer of its scope and its own client. Neither owns a datasource.
internal class PreparedLedgerRevisionGet(snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock) {
    private val issuer = ledgerIssuer(OwnerQueryDelegationProfile.LEDGER_REVISION_READ, snapshot, member, clock)
    private val client = LedgerRevisionGetHttpClient(snapshot.clientOptions)
    val proxy = ProxyLedgerRevisionGetService(issuer, client, snapshot.requestTimeout, clock)

    fun close(timeout: Duration) = client.close(timeout)
}

internal class PreparedLedgerRevisionList(
    snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock, staging: RelayStaging,
) {
    private val issuer = ledgerIssuer(OwnerQueryDelegationProfile.LEDGER_REVISIONS_LIST, snapshot, member, clock)
    private val client = LedgerRevisionListHttpClient(snapshot.clientOptions, staging.directory, staging.totalBytes, staging.pageBytes)
    val proxy = ProxyLedgerRevisionListService(issuer, client, snapshot.requestTimeout, clock)

    fun close(timeout: Duration) = client.close(timeout)
}

private fun ledgerIssuer(
    profile: OwnerQueryDelegationProfile, snapshot: OwnerQuerySnapshot, member: CurrentMemberIdProvider, clock: Clock,
): OwnerQueryDelegationIssuer {
    val issuer = IssueLedgerDelegationService(profile, member, snapshot.signer, clock)
    return OwnerQueryDelegationIssuer {
        try {
            val issued = issuer.execute()
            OwnerQueryDelegation(issued.compactToken, issued.expiresAt)
        } catch (_: DelegationSigningException) {
            throw OwnerQueryDelegationUnavailable()
        }
    }
}
