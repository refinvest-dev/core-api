package com.refinvest.core.auth.application.delegation

import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationSigner
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.shared.kernel.member.MemberId
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class IssueImportArtifactDeleteDelegationServiceTest {
    @Test
    fun `Raw-only delete issuer signs only its fixed profile and the authenticated Member`() {
        val payloads = mutableListOf<OwnerQueryDelegationPayload>()
        val issuer = IssueImportArtifactDeleteDelegationService(
            CurrentMemberIdProvider { MemberId(Long.MAX_VALUE) },
            OwnerQueryDelegationSigner {
                payloads.add(it)
                "fixture-token"
            },
            Clock.fixed(Instant.parse("2026-12-17T00:00:00.123Z"), ZoneOffset.UTC),
        )

        val first = issuer.execute()
        issuer.execute()

        assertEquals(List(2) { OwnerQueryDelegationProfile.IMPORT_ARTIFACT_DELETE }, payloads.map { it.profile })
        assertEquals("trading-review:import:artifact:delete", payloads.first().profile.scope)
        assertEquals("refinvest:trading-review:import:v1", payloads.first().profile.audience)
        assertEquals(List(2) { MemberId(Long.MAX_VALUE) }, payloads.map { it.memberId })
        assertEquals(2, payloads.map { it.tokenId }.distinct().size)
        assertEquals(Instant.parse("2026-12-17T00:00:00Z"), first.issuedAt)
        assertEquals(first.issuedAt.plusSeconds(60), first.expiresAt)
    }

    @Test
    fun `Raw-only delete issuer cannot sign without an authenticated Member`() {
        var signCalls = 0
        val issuer = IssueImportArtifactDeleteDelegationService(
            CurrentMemberIdProvider { error("no principal") },
            OwnerQueryDelegationSigner {
                signCalls++
                "unused"
            },
            Clock.systemUTC(),
        )

        assertFailsWith<IllegalStateException> { issuer.execute() }
        assertEquals(0, signCalls)
    }
}
