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

class IssueAnalysisDelegationServiceTest {
    private val scopes = mapOf(
        OwnerQueryDelegationProfile.ANALYSIS_ADMIT to "trading-review:analysis:admit",
        OwnerQueryDelegationProfile.ANALYSIS_RUN_READ to "trading-review:analysis:run:read",
        OwnerQueryDelegationProfile.ANALYSIS_RUNS_LIST to "trading-review:analysis:runs:list",
        OwnerQueryDelegationProfile.ANALYSIS_REVIEW_READ to "trading-review:analysis:review:read",
        OwnerQueryDelegationProfile.ANALYSIS_METRIC_READ to "trading-review:analysis:metric:read",
        OwnerQueryDelegationProfile.ANALYSIS_METRIC_PAIRS_LIST to "trading-review:analysis:metric-pairs:list",
        OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNITS_LIST to "trading-review:analysis:review-units:list",
        OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_READ to "trading-review:analysis:review-unit:read",
        OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_EVIDENCE_READ to "trading-review:analysis:review-unit-evidence:read",
    )

    @Test
    fun `each operation signs its own scope for the authenticated Member`() {
        for ((profile, scope) in scopes) {
            val payloads = mutableListOf<OwnerQueryDelegationPayload>()
            val issuer = IssueAnalysisDelegationService(profile, CurrentMemberIdProvider { MemberId(Long.MAX_VALUE) },
                OwnerQueryDelegationSigner { payloads.add(it); "fixture-token" },
                Clock.fixed(Instant.parse("2026-12-27T00:00:00.123Z"), ZoneOffset.UTC))
            val first = issuer.execute()
            issuer.execute()

            assertEquals(List(2) { profile }, payloads.map { it.profile })
            assertEquals(scope, payloads.first().profile.scope)
            assertEquals("refinvest:trading-review:analysis:v1", payloads.first().profile.audience)
            assertEquals(profile == OwnerQueryDelegationProfile.ANALYSIS_ADMIT, profile.isWrite)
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
            assertFailsWith<IllegalArgumentException>(profile.name) { IssueAnalysisDelegationService(profile, member, signer, Clock.systemUTC()) }
        }
        val issuer = IssueAnalysisDelegationService(OwnerQueryDelegationProfile.ANALYSIS_ADMIT, member, signer, Clock.systemUTC())
        assertFailsWith<IllegalStateException> { issuer.execute() }
    }
}
