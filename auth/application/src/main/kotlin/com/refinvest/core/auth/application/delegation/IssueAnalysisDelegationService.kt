package com.refinvest.core.auth.application.delegation

import com.refinvest.core.auth.port.inbound.delegation.IssueAnalysisDelegationUseCase
import com.refinvest.core.auth.port.inbound.delegation.OwnerQueryDelegationResult
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationSigner
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import java.time.Clock
import java.util.UUID

// One issuer per analysis operation (ADR-102·106·107). The composition fixes its profile; a caller cannot widen it.
class IssueAnalysisDelegationService(
    profile: OwnerQueryDelegationProfile,
    member: CurrentMemberIdProvider,
    signer: OwnerQueryDelegationSigner,
    clock: Clock,
    newTokenId: () -> String = { UUID.randomUUID().toString() },
) : IssueAnalysisDelegationUseCase {
    init {
        require(profile.audience == OwnerQueryDelegationProfile.ANALYSIS_AUDIENCE) { "Analysis delegation profile required" }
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
