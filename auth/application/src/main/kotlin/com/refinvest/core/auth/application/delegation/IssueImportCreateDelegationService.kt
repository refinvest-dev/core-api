package com.refinvest.core.auth.application.delegation

import com.refinvest.core.auth.port.inbound.delegation.IssueImportCreateDelegationUseCase
import com.refinvest.core.auth.port.inbound.delegation.OwnerQueryDelegationResult
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationSigner
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import java.time.Clock
import java.util.UUID

// Separate capability: the caller cannot choose a scope when invoking execute.
class IssueImportCreateDelegationService(
    member: CurrentMemberIdProvider,
    signer: OwnerQueryDelegationSigner,
    clock: Clock,
    newTokenId: () -> String = { UUID.randomUUID().toString() },
) : IssueImportCreateDelegationUseCase {
    private val issuer = IssueOwnerQueryDelegationService(member, OwnerQueryDelegationSigner { payload ->
        signer.sign(OwnerQueryDelegationPayload(
            payload.memberId, payload.tokenId, payload.issuedAt, OwnerQueryDelegationProfile.IMPORT_CREATE,
        ))
    }, clock, newTokenId)

    override fun execute(): OwnerQueryDelegationResult = issuer.execute()
}
