package com.refinvest.core.auth.application.delegation

import com.refinvest.core.auth.port.inbound.delegation.IssueLedgerDelegationUseCase
import com.refinvest.core.auth.port.inbound.delegation.OwnerQueryDelegationResult
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationSigner
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import java.time.Clock
import java.util.UUID

// One issuer per LedgerRevision read (ADR-103). The composition fixes its profile; a caller cannot widen it.
class IssueLedgerDelegationService(
    profile: OwnerQueryDelegationProfile,
    member: CurrentMemberIdProvider,
    signer: OwnerQueryDelegationSigner,
    clock: Clock,
    newTokenId: () -> String = { UUID.randomUUID().toString() },
) : IssueLedgerDelegationUseCase {
    init {
        require(profile.audience == OwnerQueryDelegationProfile.LEDGER_AUDIENCE) { "Ledger delegation profile required" }
    }

    private val issuer = IssueOwnerQueryDelegationService(
        member,
        OwnerQueryDelegationSigner { payload ->
            signer.sign(OwnerQueryDelegationPayload(payload.memberId, payload.tokenId, payload.issuedAt, profile))
        },
        clock,
        newTokenId,
    )

    override fun execute(): OwnerQueryDelegationResult = issuer.execute()
}
