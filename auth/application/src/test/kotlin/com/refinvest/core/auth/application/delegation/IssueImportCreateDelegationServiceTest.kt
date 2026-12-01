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

class IssueImportCreateDelegationServiceTest {
    @Test
    fun `creation capability fixes its profile and uses only the authenticated principal`() {
        val payloads = mutableListOf<OwnerQueryDelegationPayload>()
        val service = IssueImportCreateDelegationService(
            CurrentMemberIdProvider { MemberId(Long.MAX_VALUE) },
            OwnerQueryDelegationSigner {
                payloads.add(it)
                "test-only-token"
            },
            Clock.fixed(Instant.parse("2026-11-28T00:00:00.123Z"), ZoneOffset.UTC),
        )

        val first = service.execute()
        val second = service.execute()

        assertEquals(List(2) { OwnerQueryDelegationProfile.IMPORT_CREATE }, payloads.map { it.profile })
        assertEquals(List(2) { MemberId(Long.MAX_VALUE) }, payloads.map { it.memberId })
        assertEquals(2, payloads.map { it.tokenId }.distinct().size)
        assertEquals(0, first.issuedAt.nano)
        assertEquals(first.issuedAt.plusSeconds(60), second.expiresAt)
    }

    @Test
    fun `missing authenticated principal never signs`() {
        var calls = 0
        val service = IssueImportCreateDelegationService(
            CurrentMemberIdProvider { error("no principal") },
            OwnerQueryDelegationSigner {
                calls++
                "unused"
            },
            Clock.systemUTC(),
        )

        assertFailsWith<IllegalStateException> { service.execute() }
        assertEquals(0, calls)
    }
}
