package com.refinvest.core.auth.adapter.security.authority

import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.Payload
import com.nimbusds.jose.crypto.RSASSASigner
import com.refinvest.core.auth.adapter.security.delegation.NimbusOwnerQueryDelegationSigner
import com.refinvest.core.auth.adapter.security.delegation.OwnerQuerySigningKey
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.shared.kernel.member.MemberId
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AccountListProfileTest {
    private val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val key = OwnerQuerySigningKey.prepare("list-k1",pair.public as RSAPublicKey,pair.private as RSAPrivateKey)
    private val issuer = "https://issuer.invalid/list"
    private val signer = NimbusOwnerQueryDelegationSigner(issuer) {key}
    private val verifier = NimbusAuthorityDelegationVerifier(mapOf((issuer to "list-k1") to (pair.public as RSAPublicKey)))
    private val now = Instant.ofEpochSecond(1794096000)

    @Test
    fun `each server profile round trips its actual scope without adding token claims`() {
        for (profile in OwnerQueryDelegationProfile.entries) {
            val compact=signer.sign(OwnerQueryDelegationPayload(MemberId(Long.MAX_VALUE),"profile-jti",now,profile))
            val signed=JWSObject.parse(compact)
            val verified=assertNotNull(verifier.verify(compact,"core-api",now))
            assertEquals(profile.scope,verified.scope)
            val audience = when (profile) {
                OwnerQueryDelegationProfile.IMPORT_CREATE, OwnerQueryDelegationProfile.IMPORT_SESSION_GET,
                OwnerQueryDelegationProfile.IMPORT_SESSION_LIST,
                OwnerQueryDelegationProfile.IMPORT_ARTIFACT_UPLOAD,
                OwnerQueryDelegationProfile.IMPORT_ARTIFACT_DELETE,
                OwnerQueryDelegationProfile.IMPORT_VALIDATE,
                OwnerQueryDelegationProfile.IMPORT_RETRY,
                OwnerQueryDelegationProfile.IMPORT_SESSION_DELETE -> "refinvest:trading-review:import:v1"
                OwnerQueryDelegationProfile.ACCOUNT_CREATE,
                OwnerQueryDelegationProfile.BOOK_CREATE,
                OwnerQueryDelegationProfile.ACCOUNT_DELETE,
                OwnerQueryDelegationProfile.BOOK_DELETE -> "refinvest:trading-review:account-book:v1"
                OwnerQueryDelegationProfile.ANALYSIS_ADMIT,
                OwnerQueryDelegationProfile.ANALYSIS_RUN_READ,
                OwnerQueryDelegationProfile.ANALYSIS_RUNS_LIST,
                OwnerQueryDelegationProfile.ANALYSIS_REVIEW_READ,
                OwnerQueryDelegationProfile.ANALYSIS_METRIC_READ,
                OwnerQueryDelegationProfile.ANALYSIS_METRIC_PAIRS_LIST,
                OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNITS_LIST,
                OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_READ,
                OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_EVIDENCE_READ -> "refinvest:trading-review:analysis:v1"
                OwnerQueryDelegationProfile.LEDGER_REVISION_READ,
                OwnerQueryDelegationProfile.LEDGER_REVISIONS_LIST -> "refinvest:trading-review:ledger:v1"
                else -> "refinvest:trading-review:owner-query:v1"
            }
            assertEquals(audience, verified.audience)
            assertEquals(audience, signed.payload.toJSONObject()["aud"])
            assertEquals(Long.MAX_VALUE,verified.subject)
            assertEquals(9,signed.payload.toJSONObject().size)
            assertNull(verifier.verify(compact,"gateway",now))
            assertNull(verifier.verify(compact,"core-api",now.plusSeconds(65)))
        }
    }

    @Test
    fun `Book creation requires the write audience and core actor on the signed token`() {
        val compact = signer.sign(OwnerQueryDelegationPayload(MemberId(1), "book-jti", now, OwnerQueryDelegationProfile.BOOK_CREATE))
        val token = JWSObject.parse(compact)
        val claims = token.payload.toJSONObject()
        val wrongAudience = LinkedHashMap(claims).apply { put("aud", OwnerQueryDelegationProfile.AUDIENCE) }
        val gatewayActor = LinkedHashMap(claims).apply { put("act", mapOf("sub" to "gateway")) }
        fun sign(fields: Map<String, Any>): String = JWSObject(token.header, Payload(fields)).apply {
            sign(RSASSASigner(pair.private as RSAPrivateKey))
        }.serialize()

        assertNull(verifier.verify(sign(wrongAudience), "core-api", now))
        assertNull(verifier.verify(sign(gatewayActor), "gateway", now))
        assertEquals("trading-review:owner:books:create", verifier.verify(compact, "core-api", now)?.scope)
    }

    @Test
    fun `Import creation binds its audience scope and signed Core actor`() {
        val compact = signer.sign(OwnerQueryDelegationPayload(MemberId(1), "import-jti", now, OwnerQueryDelegationProfile.IMPORT_CREATE))
        val token = JWSObject.parse(compact)
        for ((key, value) in listOf(
            "aud" to "refinvest:trading-review:account-book:v1",
            "scope" to "trading-review:owner:books:create",
            "scope" to "trading-review:import:read",
            "act" to mapOf("sub" to "gateway"),
        )) {
            val claims = LinkedHashMap(token.payload.toJSONObject()).apply { put(key, value) }
            val signed = JWSObject(token.header, Payload(claims)).apply {
                sign(RSASSASigner(pair.private as RSAPrivateKey))
            }.serialize()
            assertNull(verifier.verify(signed, if (key == "act") "gateway" else "core-api", now))
        }
        assertEquals("trading-review:import:create", verifier.verify(compact, "core-api", now)?.scope)
    }

    @Test
    fun `unknown array multiple and proposed alias profiles remain invalid`() {
        val token=JWSObject.parse(signer.sign(OwnerQueryDelegationPayload(MemberId(1),"profile-jti",now,OwnerQueryDelegationProfile.ACCOUNT_LIST)))
        for ((name,value) in listOf(
            "scope" to "trading-review:owner:*", "scope" to listOf(OwnerQueryDelegationProfile.ACCOUNT_LIST.scope),
            "scope" to "trading-review:owner:read trading-review:owner:accounts:list", "scope" to "trading-review:owner:books:*",
            "scope" to "trading-review:owner:accounts:create", "scope" to "trading-review:owner:books:create",
            "scope" to "trading-review:owner:delete", "scope" to "trading-review:owner:books:delete",
            "scope" to "trading-review:owner:accounts:delete", "scope" to "trading-review:import:artifact:delete",
            "scope" to "trading-review:import:validate", "scope" to "trading-review:import:retry", "scope" to "trading-review:import:admit",
            "scope" to "trading-review:import:session:delete", "scope" to "trading-review:import:delete",
            "scope" to "trading-review:analysis:admit", "scope" to "trading-review:analysis:run:read",
            "scope" to "trading-review:analysis:*", "aud" to "refinvest:trading-review:analysis:v1",
            "scope" to "trading-review:ledger:revision:read", "scope" to "trading-review:ledger:revisions:list",
            "scope" to "trading-review:ledger:*", "aud" to "refinvest:trading-review:ledger:v1",
            "aud" to "refinvest:trading-review:account-book:v1",
            "aud" to "refinvest:trading-review:account-list:v1", "aud" to listOf(OwnerQueryDelegationProfile.AUDIENCE),
        )) {
            val claims=LinkedHashMap(token.payload.toJSONObject()).apply{put(name,value)}
            val changed=JWSObject(token.header,Payload(claims)).apply{sign(RSASSASigner(pair.private as RSAPrivateKey))}.serialize()
            assertNull(verifier.verify(changed,"core-api",now))
        }
    }
}
