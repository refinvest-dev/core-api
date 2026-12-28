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

class IssueLedgerDelegationServiceTest {
    private val scopes = mapOf(
        OwnerQueryDelegationProfile.LEDGER_REVISION_READ to "trading-review:ledger:revision:read",
        OwnerQueryDelegationProfile.LEDGER_REVISIONS_LIST to "trading-review:ledger:revisions:list",
    )

    @Test
    fun `each read signs its own scope for the authenticated Member`() {
        for ((profile, scope) in scopes) {
            val payloads = mutableListOf<OwnerQueryDelegationPayload>()
            val issuer = IssueLedgerDelegationService(profile, CurrentMemberIdProvider { MemberId(Long.MAX_VALUE) },
                OwnerQueryDelegationSigner { payloads.add(it); "fixture-token" },
                Clock.fixed(Instant.parse("2026-12-27T00:00:00.123Z"), ZoneOffset.UTC))
            val first = issuer.execute()
            issuer.execute()

            assertEquals(List(2) { profile }, payloads.map { it.profile })
            assertEquals(scope, payloads.first().profile.scope)
            assertEquals("refinvest:trading-review:ledger:v1", payloads.first().profile.audience)
            assertEquals(false, profile.isWrite)
            assertEquals(List(2) { MemberId(Long.MAX_VALUE) }, payloads.map { it.memberId })
            assertEquals(2, payloads.map { it.tokenId }.distinct().size)
            assertEquals(Instant.parse("2026-12-27T00:00:00Z"), first.issuedAt)
            assertEquals(first.issuedAt.plusSeconds(60), first.expiresAt)
        }
    }

    @Test
    fun `no other profile and no anonymous request can be signed`() {
        val signer = OwnerQueryDelegationSigner { error("must not sign") }
        val member = CurrentMemberIdProvider { error("no principal") }
        for (profile in OwnerQueryDelegationProfile.entries - scopes.keys) {
            assertFailsWith<IllegalArgumentException>(profile.name) { IssueLedgerDelegationService(profile, member, signer, Clock.systemUTC()) }
        }
        val issuer = IssueLedgerDelegationService(OwnerQueryDelegationProfile.LEDGER_REVISION_READ, member, signer, Clock.systemUTC())
        assertFailsWith<IllegalStateException> { issuer.execute() }
    }
}
