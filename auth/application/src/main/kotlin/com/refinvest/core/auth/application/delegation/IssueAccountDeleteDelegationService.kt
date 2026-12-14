package com.refinvest.core.auth.application.delegation

import com.refinvest.core.auth.port.inbound.delegation.IssueAccountDeleteDelegationUseCase
import com.refinvest.core.auth.port.inbound.delegation.OwnerQueryDelegationResult
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationSigner
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import java.time.Clock
import java.util.UUID

class IssueAccountDeleteDelegationService(
    member: CurrentMemberIdProvider,
    signer: OwnerQueryDelegationSigner,
    clock: Clock,
    newTokenId: () -> String = { UUID.randomUUID().toString() },
) : IssueAccountDeleteDelegationUseCase {
    private val issuer = IssueOwnerQueryDelegationService(
        member,
        OwnerQueryDelegationSigner { payload ->
            signer.sign(OwnerQueryDelegationPayload(
                payload.memberId, payload.tokenId, payload.issuedAt, OwnerQueryDelegationProfile.ACCOUNT_DELETE,
            ))
        },
        clock,
        newTokenId,
    )

    override fun execute(): OwnerQueryDelegationResult = issuer.execute()
}
