package com.refinvest.core.auth.application.delegation

import com.refinvest.core.auth.port.inbound.delegation.IssueImportArtifactUploadDelegationUseCase
import com.refinvest.core.auth.port.inbound.delegation.OwnerQueryDelegationResult
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationSigner
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import java.time.Clock
import java.util.UUID

class IssueImportArtifactUploadDelegationService(
    member: CurrentMemberIdProvider,
    signer: OwnerQueryDelegationSigner,
    clock: Clock,
    newTokenId: () -> String = { UUID.randomUUID().toString() },
) : IssueImportArtifactUploadDelegationUseCase {
    private val issuer = IssueOwnerQueryDelegationService(member, OwnerQueryDelegationSigner { payload ->
        signer.sign(
            OwnerQueryDelegationPayload(
                payload.memberId, payload.tokenId, payload.issuedAt, OwnerQueryDelegationProfile.IMPORT_ARTIFACT_UPLOAD,
            ),
        )
    }, clock, newTokenId)

    override fun execute(): OwnerQueryDelegationResult = issuer.execute()
}
