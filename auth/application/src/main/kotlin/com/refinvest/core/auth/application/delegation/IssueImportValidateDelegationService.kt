package com.refinvest.core.auth.application.delegation

import com.refinvest.core.auth.port.inbound.delegation.IssueImportValidateDelegationUseCase
import com.refinvest.core.auth.port.inbound.delegation.OwnerQueryDelegationResult
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationSigner
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import java.time.Clock
import java.util.UUID

// ImportSession validation admission (ADR-099): the audience and scope are fixed by the profile,
// never supplied by the caller.
class IssueImportValidateDelegationService(
    member: CurrentMemberIdProvider,
    signer: OwnerQueryDelegationSigner,
    clock: Clock,
    newTokenId: () -> String = { UUID.randomUUID().toString() },
) : IssueImportValidateDelegationUseCase {
    private val issuer = IssueOwnerQueryDelegationService(
        member,
        OwnerQueryDelegationSigner { payload ->
            signer.sign(OwnerQueryDelegationPayload(
                payload.memberId, payload.tokenId, payload.issuedAt, OwnerQueryDelegationProfile.IMPORT_VALIDATE,
            ))
        },
        clock,
        newTokenId,
    )

    override fun execute(): OwnerQueryDelegationResult = issuer.execute()
}
