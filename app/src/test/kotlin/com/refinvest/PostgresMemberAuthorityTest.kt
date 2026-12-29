package com.refinvest

import com.refinvest.core.auth.adapter.out.persistence.JdbcMemberAuthorityControlStore
import com.refinvest.core.auth.adapter.out.persistence.JdbcMemberAuthorityReader
import com.refinvest.core.auth.adapter.security.authority.NimbusAuthorityDelegationVerifier
import com.refinvest.core.auth.adapter.security.authority.OpaqueAuthorityCredentialVerifier
import com.refinvest.core.auth.adapter.security.delegation.NimbusOwnerQueryDelegationSigner
import com.refinvest.core.auth.adapter.security.delegation.OwnerQuerySigningKey
import com.refinvest.core.auth.adapter.web.authority.MemberAuthorityController
import com.refinvest.core.auth.application.authority.AuthenticateAuthorityCallerService
import com.refinvest.core.auth.application.authority.CheckMemberAuthorityService
import com.refinvest.core.auth.application.delegation.IssueAccountDeleteDelegationService
import com.refinvest.core.auth.application.delegation.IssueBookCreateDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportArtifactDeleteDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportArtifactUploadDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportCreateDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportSessionDeleteDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportSessionGetDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportSessionListDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportRetryDelegationService
import com.refinvest.core.auth.application.delegation.IssueImportValidateDelegationService
import com.refinvest.core.auth.port.inbound.authority.CheckMemberAuthorityCommand
import com.refinvest.core.auth.port.inbound.authority.MemberAuthorityUnavailableException
import com.refinvest.core.auth.port.outbound.authority.MemberAuthorityReader
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationPayload
import com.refinvest.core.auth.port.outbound.delegation.OwnerQueryDelegationProfile
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.shared.kernel.member.MemberId
import com.zaxxer.hikari.HikariDataSource
import jakarta.servlet.http.Cookie
import java.net.URI
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.sql.DriverManager
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.*
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.transaction.support.TransactionTemplate

@EnabledIfEnvironmentVariable(named = "AUTH_TEST_JDBC_URL", matches = ".+")
class PostgresMemberAuthorityTest {
    @Test
    fun `explicit grants allow while member existence role and absent access rows never grant`() = fixture { f ->
        assertTrue(f.check().active)
        assertEquals(2, f.check().identity?.policyRevision)
        f.jdbc.update("INSERT INTO members(id,role) VALUES (2,'ADMIN')")
        assertFalse(f.check(2).active)
        assertFalse(f.check(999).active)
        f.tx.execute { assertTrue(f.store.registerMember(MemberId(2))) }
        assertFalse(f.check(2).active)
    }

    @Test
    fun `control CAS and rollback preserve the committed policy and immutable initial registration`() = fixture { f ->
        f.tx.execute {
            assertFalse(f.store.registerMember(MemberId(1)))
            assertFalse(f.store.setMemberAllowed(MemberId(1), 1, false))
        }
        assertTrue(f.check().active)
        assertFailsWith<IllegalStateException> {
            f.tx.execute {
                assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false))
                error("Synthetic rollback")
            }
        }
        assertTrue(f.check().active)
        f.tx.execute { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.check().active)
    }

    @Test
    fun `an in flight uncommitted block allows the old snapshot and the first post commit check denies`() = fixture { f ->
        val changed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val block = executor.submit {
                f.tx.execute {
                    assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false))
                    changed.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                }
            }
            assertTrue(changed.await(10, TimeUnit.SECONDS))
            assertTrue(f.check().active)
            release.countDown()
            block.get(15, TimeUnit.SECONDS)
            assertFalse(f.check().active)
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(20, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `caller authority caller kid and jti revocations are current and isolated`() = fixture { f ->
        for (caller in listOf("core-api", "trading-review-api")) {
            f.tx.execute { assertTrue(f.store.setCallerEnabled(caller, 2, false)) }
            assertFalse(f.check().active)
            f.tx.execute { assertTrue(f.store.setCallerEnabled(caller, 3, true)) }
            assertTrue(f.check().active)
        }
        f.tx.execute { assertTrue(f.store.setKeyEnabled(ISSUER, "k1", 2, false)) }
        assertFalse(f.check().active)
        f.tx.execute { assertTrue(f.store.setKeyEnabled(ISSUER, "k1", 3, true)) }
        assertTrue(f.check().active)
        val later = Instant.ofEpochSecond(Instant.now().epochSecond + 65)
        f.tx.execute {
            f.store.revokeToken(ISSUER, hash(JTI), later)
            f.store.revokeToken(ISSUER, hash(JTI), later.minusSeconds(10))
        }
        assertFalse(f.check().active)
        assertEquals(later, f.jdbc.queryForObject("SELECT retain_until FROM auth_authority_revocations", Timestamp::class.java)?.toInstant())
        assertTrue(f.check(tokenId = "other-test-only-jti").active)
    }

    @Test
    fun `missing policy schema readiness or database state are unavailable rather than inactive`() = fixture { f ->
        f.jdbc.update("UPDATE auth_authority_policy SET ready=false")
        assertFailsWith<MemberAuthorityUnavailableException> { f.check() }
        f.jdbc.update("UPDATE auth_authority_policy SET ready=true,schema_version=2")
        assertFailsWith<MemberAuthorityUnavailableException> { f.check() }
        f.jdbc.update("DELETE FROM auth_authority_policy")
        assertFailsWith<MemberAuthorityUnavailableException> { f.check() }
        f.jdbc.execute("DROP TABLE auth_authority_revocations")
        val failure = assertFailsWith<MemberAuthorityUnavailableException> { f.check() }
        assertNull(failure.cause)
    }

    @Test
    fun `snapshot checks time again after an earlier valid signature decision`() = fixture { f ->
        val past = Instant.now().minusSeconds(120)
        val service = CheckMemberAuthorityService(f.verifier, f.reader, Clock.fixed(past, ZoneOffset.UTC))
        assertFalse(service.execute(f.command(at = past)).active)
    }

    @Test
    fun `control writes require their actual primary write transaction and reads reject caller transactions`() = fixture { f ->
        assertFailsWith<IllegalStateException> { f.store.setMemberAllowed(MemberId(1), 2, false) }
        val readOnly = TransactionTemplate(DataSourceTransactionManager(f.source)).apply { isReadOnly = true }
        assertFailsWith<IllegalStateException> { readOnly.execute { f.store.setMemberAllowed(MemberId(1), 2, false) } }
        assertFailsWith<MemberAuthorityUnavailableException> { f.tx.execute { f.check() } }
        f.otherSource().use { other ->
            assertFailsWith<IllegalStateException> {
                TransactionTemplate(DataSourceTransactionManager(other)).execute { f.store.setMemberAllowed(MemberId(1), 2, false) }
            }
        }
        assertTrue(f.check().active)
    }

    @Test
    fun `member deletion is restricted even after access is blocked`() = fixture { f ->
        f.tx.execute { f.store.setMemberAllowed(MemberId(1), 2, false) }
        assertFailsWith<Exception> { f.tx.execute { f.jdbc.update("DELETE FROM members WHERE id=1") } }
        assertEquals(1, f.jdbc.queryForObject("SELECT count(*) FROM members", Int::class.java))
    }

    @Test
    fun `HTTP response binds the real signature and database decision without inactive identity`() = fixture { f ->
        f.http().use { h ->
            val body = f.body(h)
            val allowed = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL").contentType("application/json").content(body)).andReturn().response
            assertEquals(200, allowed.status)
            assertEquals("no-store", allowed.getHeader("Cache-Control"))
            val json = h.mapper.readValue(allowed.contentAsString, Map::class.java)
            assertEquals(true, json["active"])
            assertEquals("1", json["sub"])
            assertEquals("2", json["policyRevision"])
            assertEquals(setOf("active", "checkId", "tokenSha256", "checkedAt", "sub", "actor", "iss", "aud", "scope", "jti", "exp", "policyRevision"), json.keys)
            val originalToken = h.mapper.readValue(body, Map::class.java)["delegation"] as String
            assertEquals(hash(originalToken), json["tokenSha256"])
            f.tx.execute { f.store.setMemberAllowed(MemberId(1), 2, false) }
            val denied = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL").contentType("application/json").content(body)).andReturn().response
            val inactive = h.mapper.readValue(denied.contentAsString, Map::class.java)
            assertEquals(200, denied.status)
            assertEquals(false, inactive["active"])
            assertEquals(setOf("active", "checkId", "tokenSha256", "checkedAt"), inactive.keys)
        }
    }

    @Test
    fun `HTTP accepts only the independent service credential and retains browser CSRF protection`() = fixture { f ->
        f.http().use { h ->
            val body = f.body(h)
            for (credential in listOf("wrong", f.command().delegation, "", " ")) {
                val request = post(PATH).cookie(Cookie("access_token", "browser-cookie"))
                    .contentType("application/json").content(body)
                if (credential.isNotEmpty()) request.header("Authorization", "Bearer $credential")
                val response = h.mvc.perform(request).andReturn().response
                assertEquals(401, response.status)
                assertEquals("no-store", response.getHeader("Cache-Control"))
                assertNull(response.getHeader("WWW-Authenticate"))
                assertTrue(response.contentAsString.contains("AUTHORITY_SERVICE_AUTHENTICATION_FAILED"))
            }
            val duplicate = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(401, duplicate.status)
            assertNull(duplicate.getHeader("WWW-Authenticate"))
            assertEquals(0, f.reads.get())
            assertEquals(403, h.mvc.perform(post("/browser-probe").header("Authorization", "Bearer $CREDENTIAL")).andReturn().response.status)
        }
    }

    @Test
    fun `HTTP rejects malformed unknown duplicate oversized and trailing input before authority lookup`() = fixture { f ->
        f.http().use { h ->
            val body = f.body(h)
            val cases = listOf("{}", body.dropLast(1) + ",\"ownerId\":\"1\"}",
                body.dropLast(1) + ",\"checkId\":\"" + "0".repeat(32) + "\"}",
                body + "{}", body.replace("expectedActor", "ExpectedActor"), " ".repeat(8193),
                body.replace("\"checkId\":", "\"ignored\":"))
            for (bad in cases) {
                val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                    .contentType("application/json").content(bad)).andReturn().response
                assertEquals(400, response.status)
                assertEquals("no-store", response.getHeader("Cache-Control"))
                assertFalse(response.contentAsString.contains(f.command().delegation))
            }
            assertEquals(0, f.reads.get())
        }
    }

    @Test
    fun `HTTP invalid delegation is inactive and authority outage is a safe 503`() = fixture { f ->
        f.http().use { h ->
            val invalid = h.mapper.writeValueAsString(mapOf("delegation" to "not-a-jwt", "expectedActor" to "core-api", "checkId" to "0".repeat(32)))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL").contentType("application/json").content(invalid)).andReturn().response
            assertEquals(200, response.status)
            assertEquals(false, h.mapper.readValue(response.contentAsString, Map::class.java)["active"])
            assertEquals(0, f.reads.get())
            f.jdbc.update("UPDATE auth_authority_policy SET ready=false")
            val failed = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL").contentType("application/json").content(f.body(h))).andReturn().response
            assertEquals(503, failed.status)
            val error = h.mapper.readValue(failed.contentAsString, Map::class.java)
            assertEquals("AUTHORITY_UNAVAILABLE", error["code"])
            assertEquals(true, error["retryable"])
            assertEquals(setOf("code", "message", "traceId", "retryable"), error.keys)
        }
    }

    @Test
    fun `list scope binds actual primary authority receipt and current caller key jti member state`() = fixture { f ->
        val token = signer.sign(OwnerQueryDelegationPayload(MemberId(1), JTI, Instant.ofEpochSecond(Instant.now().epochSecond),
            OwnerQueryDelegationProfile.ACCOUNT_LIST))
        val command = CheckMemberAuthorityCommand(token, "core-api", "0".repeat(32))
        val allowed = f.service.execute(command)
        assertTrue(allowed.active)
        assertEquals(OwnerQueryDelegationProfile.ACCOUNT_LIST.scope, allowed.identity?.scope)
        assertEquals(hash(token), allowed.tokenSha256)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf("delegation" to token, "expectedActor" to "core-api", "checkId" to command.checkId))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL").contentType("application/json").content(body)).andReturn().response
            assertEquals(200, response.status)
            val fields = h.mapper.readValue(response.contentAsString, Map::class.java)
            assertEquals(OwnerQueryDelegationProfile.ACCOUNT_LIST.scope, fields["scope"])
            assertEquals(hash(token), fields["tokenSha256"])
            assertEquals("no-store", response.getHeader("Cache-Control"))
        }

        for (caller in listOf("core-api", "trading-review-api")) {
            f.tx.execute { assertTrue(f.store.setCallerEnabled(caller, 2, false)) }
            assertFalse(f.service.execute(command).active)
            f.tx.execute { assertTrue(f.store.setCallerEnabled(caller, 3, true)) }
        }
        f.tx.execute { assertTrue(f.store.setKeyEnabled(ISSUER, "k1", 2, false)) }
        assertFalse(f.service.execute(command).active)
        f.tx.execute { assertTrue(f.store.setKeyEnabled(ISSUER, "k1", 3, true)) }
        f.tx.execute { f.store.revokeToken(ISSUER, hash(JTI), Instant.now().plusSeconds(65)) }
        assertFalse(f.service.execute(command).active)

        val fresh = CheckMemberAuthorityCommand(signer.sign(OwnerQueryDelegationPayload(MemberId(1), "list-fresh-jti",
            Instant.ofEpochSecond(Instant.now().epochSecond), OwnerQueryDelegationProfile.ACCOUNT_LIST)), "core-api", command.checkId)
        assertTrue(f.service.execute(fresh).active)
        f.tx.execute { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(fresh).active)
    }


    @Test
    fun `Book authority defaults deny and its CAS grant is independent from legacy read scopes`() = fixture { f ->
        val command = f.bookCommand()
        assertFalse(f.service.execute(command).active)
        assertTrue(f.check().active)
        assertFailsWith<IllegalStateException> { f.store.setBookListAllowed("core-api", 2, true) }
        f.tx.execute {
            assertFalse(f.store.setBookListAllowed("core-api", 1, true))
            assertTrue(f.store.setBookListAllowed("core-api", 2, true))
        }
        val active = f.service.execute(command)
        assertTrue(active.active)
        assertEquals(OwnerQueryDelegationProfile.BOOK_LIST.scope, active.identity?.scope)
        assertEquals(hash(command.delegation), active.tokenSha256)
        f.tx.execute { assertFalse(f.store.setBookListAllowed("core-api", 2, false)) }
        assertTrue(f.service.execute(command).active)
        assertFailsWith<IllegalStateException> {
            f.tx.execute {
                assertTrue(f.store.setBookListAllowed("core-api", 3, false))
                error("rollback Book permission")
            }
        }
        assertTrue(f.service.execute(command).active)
        f.tx.execute { assertTrue(f.store.setBookListAllowed("core-api", 3, false)) }
        assertFalse(f.service.execute(command).active)
        assertTrue(f.check().active)
    }

    @Test
    fun `Book operation revocation linearizes at the primary snapshot commit`() = fixture { f ->
        f.tx.execute { assertTrue(f.store.setBookListAllowed("core-api", 2, true)) }
        val command = f.bookCommand()
        val changed = CountDownLatch(1)
        val release = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val block = executor.submit {
                f.tx.execute {
                    assertTrue(f.store.setBookListAllowed("core-api", 3, false))
                    changed.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                }
            }
            assertTrue(changed.await(10, TimeUnit.SECONDS))
            assertTrue(f.service.execute(command).active)
            release.countDown()
            block.get(15, TimeUnit.SECONDS)
            assertFalse(f.service.execute(command).active)
            assertTrue(f.check().active)
        } finally {
            release.countDown()
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(20, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `old authority schema keeps metadata and Account scope but cannot grant Book scope`() = fixture { f ->
        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN book_list_allowed")
        assertTrue(f.check().active)
        val account = CheckMemberAuthorityCommand(signer.sign(OwnerQueryDelegationPayload(MemberId(1), JTI,
            Instant.ofEpochSecond(Instant.now().epochSecond), OwnerQueryDelegationProfile.ACCOUNT_LIST)), "core-api", "0".repeat(32))
        assertTrue(f.service.execute(account).active)
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(f.bookCommand()) }

        val upgrade = PostgresMemberAuthorityTest::class.java.getResource("/sql/member-authority-book-list-candidate.sql")!!.readText()
        f.jdbc.execute(upgrade)
        assertFalse(f.service.execute(f.bookCommand()).active)
        assertTrue(f.check().active)
        assertTrue(f.service.execute(account).active)
        f.tx.execute { assertTrue(f.store.setBookListAllowed("core-api", 2, true)) }
        assertTrue(f.service.execute(f.bookCommand()).active)
    }

    @Test
    fun `Book scope uses current Member caller key token state and exact HTTP receipt`() = fixture { f ->
        f.tx.execute { assertTrue(f.store.setBookListAllowed("core-api", 2, true)) }
        val command = f.bookCommand()
        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf("delegation" to command.delegation, "expectedActor" to "core-api", "checkId" to command.checkId))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, response.status)
            val fields = h.mapper.readValue(response.contentAsString, Map::class.java)
            assertEquals(OwnerQueryDelegationProfile.BOOK_LIST.scope, fields["scope"])
            assertEquals(hash(command.delegation), fields["tokenSha256"])
            assertEquals("no-store", response.getHeader("Cache-Control"))
        }
        f.tx.execute { assertTrue(f.store.setCallerEnabled("core-api", 3, false)) }
        assertFalse(f.service.execute(command).active)
        f.tx.execute { assertTrue(f.store.setCallerEnabled("core-api", 4, true)) }
        f.tx.execute { assertTrue(f.store.setCallerEnabled("trading-review-api", 2, false)) }
        assertFalse(f.service.execute(command).active)
        f.tx.execute { assertTrue(f.store.setCallerEnabled("trading-review-api", 3, true)) }
        f.tx.execute { assertTrue(f.store.setKeyEnabled(ISSUER, "k1", 2, false)) }
        assertFalse(f.service.execute(command).active)
        f.tx.execute { assertTrue(f.store.setKeyEnabled(ISSUER, "k1", 3, true)) }
        f.tx.execute { f.store.revokeToken(ISSUER, hash(JTI), Instant.now().plusSeconds(65)) }
        assertFalse(f.service.execute(command).active)
        val fresh = f.bookCommand("fresh-book-jti")
        assertTrue(f.service.execute(fresh).active)
        f.tx.execute { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(fresh).active)
    }

    @Test
    fun `Account creation authority is independently denied and returns the exact write profile`() = fixture { f ->
        val profile = OwnerQueryDelegationProfile.ACCOUNT_CREATE
        val command = CheckMemberAuthorityCommand(
            signer.sign(OwnerQueryDelegationPayload(MemberId(1), JTI,
                Instant.ofEpochSecond(Instant.now().epochSecond), profile)),
            "core-api", "0".repeat(32),
        )
        assertFalse(f.service.execute(command).active)
        assertTrue(f.check().active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN account_create_allowed")
        assertTrue(f.check().active)
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(command) }
        f.jdbc.execute(requireNotNull(javaClass.getResource("/sql/member-authority-account-create-permission-candidate.sql")).readText())
        assertFalse(f.service.execute(command).active)

        assertFailsWith<IllegalStateException> { f.store.setAccountCreateAllowed("core-api", 2, true) }
        f.tx.execute {
            assertFalse(f.store.setAccountCreateAllowed("core-api", 1, true))
            assertTrue(f.store.setAccountCreateAllowed("core-api", 2, true))
        }
        val active = f.service.execute(command)
        assertTrue(active.active)
        assertEquals("refinvest:trading-review:account-book:v1", active.identity?.audience)
        assertEquals("trading-review:owner:accounts:create", active.identity?.scope)
        assertEquals(2, active.identity?.policyRevision?.toInt())
        assertEquals(hash(command.delegation), active.tokenSha256)
        assertFalse(f.service.execute(f.bookCommand()).active)

        f.tx.execute { assertTrue(f.store.setAccountCreateAllowed("core-api", 3, false)) }
        assertFalse(f.service.execute(command).active)
        assertTrue(f.check().active)
    }

    @Test
    fun `Book creation has its own default denied permission on fresh and upgraded authority schemas`() = fixture { f ->
        val account = CheckMemberAuthorityCommand(
            signer.sign(OwnerQueryDelegationPayload(MemberId(1), JTI, Instant.now().let { Instant.ofEpochSecond(it.epochSecond) },
                OwnerQueryDelegationProfile.ACCOUNT_CREATE)),
            "core-api", "0".repeat(32),
        )
        val issuer = IssueBookCreateDelegationService(CurrentMemberIdProvider { MemberId(1) }, signer, Clock.systemUTC()) { JTI }
        val book = CheckMemberAuthorityCommand(issuer.execute().compactToken, "core-api", "1".repeat(32))

        assertFalse(f.service.execute(book).active)
        f.tx.execute { assertTrue(f.store.setAccountCreateAllowed("core-api", 2, true)) }
        assertTrue(f.service.execute(account).active)
        assertFalse(f.service.execute(book).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN book_create_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(book) }
        assertTrue(f.check().active)
        assertTrue(f.service.execute(account).active)
        val upgrade = requireNotNull(javaClass.getResource("/sql/member-authority-book-create-permission-candidate.sql")).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(book).active)
        assertEquals(3L, f.jdbc.queryForObject("SELECT revision FROM auth_authority_callers WHERE caller_id='core-api'", Long::class.java))

        assertFailsWith<IllegalStateException> { f.store.setBookCreateAllowed("core-api", 3, true) }
        f.tx.execute {
            assertFailsWith<IllegalArgumentException> { f.store.setBookCreateAllowed("gateway", 3, true) }
            assertFalse(f.store.setBookCreateAllowed("core-api", 2, true))
            assertTrue(f.store.setBookCreateAllowed("core-api", 3, true))
            assertTrue(f.store.setAccountCreateAllowed("core-api", 4, false))
        }
        assertFalse(f.service.execute(account).active)
        assertFalse(f.service.execute(f.bookCommand()).active)
        val active = f.service.execute(book)
        assertEquals("refinvest:trading-review:account-book:v1", active.identity?.audience)
        assertEquals("trading-review:owner:books:create", active.identity?.scope)
        assertEquals(2L, active.identity?.policyRevision)
        assertEquals(hash(book.delegation), active.tokenSha256)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf("delegation" to book.delegation, "expectedActor" to book.expectedActor, "checkId" to book.checkId))
            val raw = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL").contentType("application/json").content(body)).andReturn().response
            assertEquals(200, raw.status)
            assertEquals("no-store", raw.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(raw.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(book.checkId, receipt["checkId"])
            assertEquals(active.tokenSha256, receipt["tokenSha256"])
            assertEquals("trading-review:owner:books:create", receipt["scope"])
            assertEquals("refinvest:trading-review:account-book:v1", receipt["aud"])
            assertEquals("2", receipt["policyRevision"])
        }

        f.tx.execute { assertTrue(f.store.setBookCreateAllowed("core-api", 5, false)) }
        assertFalse(f.service.execute(book).active)
        assertTrue(f.check().active)
    }

    @Test
    fun `Book Member fence and the primary Auth control serialize in both commit orders`() = fixture { f ->
        MemberFenceChecks.BOOK.verifyCommitOrders(f.source)
    }

    @Test
    fun `Book Member fence requires explicit execution permission without Auth table grants`() = fixture { f ->
        MemberFenceChecks.BOOK.verifyRoleBoundary(f.source)
    }

    @Test
    fun `Import creation is denied by default and requires its own current caller grant`() = fixture { f ->
        val issuer = IssueImportCreateDelegationService(CurrentMemberIdProvider { MemberId(1) }, signer, Clock.systemUTC()) { JTI }
        val request = CheckMemberAuthorityCommand(issuer.execute().compactToken, "core-api", "2".repeat(32))
        val book = CheckMemberAuthorityCommand(
            IssueBookCreateDelegationService(CurrentMemberIdProvider { MemberId(1) }, signer, Clock.systemUTC()) { JTI }
                .execute().compactToken,
            "core-api", "3".repeat(32),
        )

        assertFalse(f.service.execute(request).active)
        f.tx.executeWithoutResult { assertTrue(f.store.setBookCreateAllowed("core-api", 2, true)) }
        assertTrue(f.service.execute(book).active)
        assertFalse(f.service.execute(request).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN import_create_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(request) }
        assertTrue(f.check().active)
        assertTrue(f.service.execute(book).active)

        val upgrade = requireNotNull(javaClass.getResource("/sql/member-authority-import-create-permission-candidate.sql")).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(request).active)
        assertEquals(3L, f.jdbc.queryForObject("SELECT revision FROM auth_authority_callers WHERE caller_id='core-api'", Long::class.java))

        assertFailsWith<IllegalStateException> { f.store.setImportCreateAllowed("core-api", 3, true) }
        f.tx.executeWithoutResult {
            assertFailsWith<IllegalArgumentException> { f.store.setImportCreateAllowed("gateway", 3, true) }
            assertFalse(f.store.setImportCreateAllowed("core-api", 2, true))
            assertTrue(f.store.setImportCreateAllowed("core-api", 3, true))
            assertTrue(f.store.setBookCreateAllowed("core-api", 4, false))
        }
        assertFalse(f.service.execute(book).active)

        val active = f.service.execute(request)
        assertEquals(hash(request.delegation), active.tokenSha256)
        assertEquals("refinvest:trading-review:import:v1", active.identity?.audience)
        assertEquals("trading-review:import:create", active.identity?.scope)
        assertEquals(2L, active.identity?.policyRevision)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf("delegation" to request.delegation,
                "expectedActor" to request.expectedActor, "checkId" to request.checkId))
            val raw = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, raw.status)
            assertEquals("no-store", raw.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(raw.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(request.checkId, receipt["checkId"])
            assertEquals(active.tokenSha256, receipt["tokenSha256"])
            assertEquals("refinvest:trading-review:import:v1", receipt["aud"])
            assertEquals("trading-review:import:create", receipt["scope"])
            assertEquals("2", receipt["policyRevision"])
        }

        f.tx.executeWithoutResult { assertTrue(f.store.setImportCreateAllowed("core-api", 5, false)) }
        assertFalse(f.service.execute(request).active)
        assertTrue(f.check().active)
    }

    @Test
    fun `ImportSession GET authority uses its own grant on the primary`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val getToken = IssueImportSessionGetDelegationService(member, signer, Clock.systemUTC()).execute().compactToken
        val createToken = IssueImportCreateDelegationService(member, signer, Clock.systemUTC()).execute().compactToken
        val get = CheckMemberAuthorityCommand(getToken, "core-api", "4".repeat(32))
        val create = CheckMemberAuthorityCommand(createToken, "core-api", "5".repeat(32))

        assertFalse(f.service.execute(get).active)
        f.tx.executeWithoutResult { assertTrue(f.store.setImportCreateAllowed("core-api", 2, true)) }
        assertTrue(f.service.execute(create).active)
        assertFalse(f.service.execute(get).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN import_session_get_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(get) }
        assertTrue(f.service.execute(create).active)
        val upgrade = requireNotNull(javaClass.getResource("/sql/member-authority-import-session-get-permission-candidate.sql")).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(get).active)

        f.tx.executeWithoutResult {
            assertFalse(f.store.setImportSessionGetAllowed("core-api", 2, true))
            assertTrue(f.store.setImportSessionGetAllowed("core-api", 3, true))
            assertTrue(f.store.setImportCreateAllowed("core-api", 4, false))
        }
        assertFalse(f.service.execute(create).active)
        val read = f.service.execute(get)
        assertTrue(read.active)
        assertEquals(get.checkId, read.checkId)
        assertEquals(hash(getToken), read.tokenSha256)
        assertEquals("refinvest:trading-review:import:v1", read.identity?.audience)
        assertEquals("trading-review:import:session:read", read.identity?.scope)

        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(get).active)
    }

    @Test
    fun `ImportSession list authority requires an independent default deny grant`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val create = IssueImportCreateDelegationService(member, signer, Clock.systemUTC()).execute().compactToken
        val single = IssueImportSessionGetDelegationService(member, signer, Clock.systemUTC()).execute().compactToken
        val list = IssueImportSessionListDelegationService(member, signer, Clock.systemUTC()).execute().compactToken
        fun check(token: String) = f.service.execute(CheckMemberAuthorityCommand(token, "core-api", "a".repeat(32)))

        f.tx.executeWithoutResult {
            assertTrue(f.store.setImportCreateAllowed("core-api", 2, true))
            assertTrue(f.store.setImportSessionGetAllowed("core-api", 3, true))
        }
        assertTrue(check(create).active)
        assertTrue(check(single).active)
        assertFalse(check(list).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN import_session_list_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { check(list) }
        assertTrue(check(single).active)
        val upgrade = requireNotNull(javaClass.getResource("/sql/member-authority-import-session-list-permission-candidate.sql")).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(check(list).active)

        f.tx.executeWithoutResult {
            assertFailsWith<IllegalArgumentException> { f.store.setImportSessionListAllowed("gateway", 4, true) }
            assertFalse(f.store.setImportSessionListAllowed("core-api", 3, true))
            assertTrue(f.store.setImportSessionListAllowed("core-api", 4, true))
            assertTrue(f.store.setImportCreateAllowed("core-api", 5, false))
            assertTrue(f.store.setImportSessionGetAllowed("core-api", 6, false))
        }
        val result = check(list)
        assertTrue(result.active)
        assertEquals("refinvest:trading-review:import:v1", result.identity?.audience)
        assertEquals("trading-review:import:sessions:list", result.identity?.scope)
        assertEquals(hash(list), result.tokenSha256)
        assertFalse(check(create).active)
        assertFalse(check(single).active)
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(check(list).active)
    }

    @Test
    fun `Import Member fence and the primary Auth control serialize in both commit orders`() = fixture { f ->
        MemberFenceChecks.IMPORT.verifyCommitOrders(f.source)
    }

    @Test
    fun `Import Member fence requires explicit execution permission without Auth table grants`() = fixture { f ->
        MemberFenceChecks.IMPORT.verifyRoleBoundary(f.source)
    }

    @Test
    fun `Book deletion requires its own current grant`() = fixture { f ->
        fun command(profile: OwnerQueryDelegationProfile) = CheckMemberAuthorityCommand(
            signer.sign(OwnerQueryDelegationPayload(MemberId(1), JTI, Instant.ofEpochSecond(Instant.now().epochSecond), profile)),
            "core-api", "0".repeat(32),
        )
        val deletion = command(OwnerQueryDelegationProfile.BOOK_DELETE)
        val creation = command(OwnerQueryDelegationProfile.BOOK_CREATE)
        f.tx.executeWithoutResult { assertTrue(f.store.setBookCreateAllowed("core-api", 2, true)) }
        assertTrue(f.service.execute(creation).active)
        assertFalse(f.service.execute(deletion).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN book_delete_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(deletion) }
        assertTrue(f.service.execute(creation).active)
        val upgrade = requireNotNull(javaClass.getResource("/sql/member-authority-book-delete-permission-candidate.sql")).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(deletion).active)

        f.tx.executeWithoutResult {
            assertEquals(1, f.jdbc.update(
                """UPDATE auth_authority_callers SET book_delete_allowed=TRUE, book_create_allowed=FALSE, revision=revision+1
                   WHERE caller_id='core-api' AND revision=3""".trimIndent(),
            ))
        }
        val approved = f.service.execute(deletion)
        assertTrue(approved.active)
        assertEquals("refinvest:trading-review:account-book:v1", approved.identity?.audience)
        assertEquals("trading-review:owner:books:delete", approved.identity?.scope)
        assertEquals(2L, approved.identity?.policyRevision)
        assertEquals(hash(deletion.delegation), approved.tokenSha256)
        assertFalse(f.service.execute(creation).active)

        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(deletion).active)
    }

    @Test
    fun `Account deletion has a separate default deny grant and a bound authority response`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val clock = Clock.systemUTC()
        val accountToken = IssueAccountDeleteDelegationService(member, signer, clock).execute().compactToken
        val bookToken = signer.sign(OwnerQueryDelegationPayload(
            MemberId(1), "book-delete-jti", Instant.ofEpochSecond(clock.instant().epochSecond), OwnerQueryDelegationProfile.BOOK_DELETE,
        ))
        fun command(token: String) = CheckMemberAuthorityCommand(token, "core-api", "a".repeat(32))
        val accountDelete = command(accountToken)
        val bookDelete = command(bookToken)

        f.jdbc.update("UPDATE auth_authority_callers SET book_delete_allowed=true WHERE caller_id='core-api'")
        assertTrue(f.service.execute(bookDelete).active)
        assertFalse(f.service.execute(accountDelete).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN account_delete_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(accountDelete) }
        assertTrue(f.service.execute(bookDelete).active)
        val upgrade = requireNotNull(
            javaClass.getResource("/sql/member-authority-account-delete-permission-candidate.sql"),
        ).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(accountDelete).active)
        f.jdbc.update("UPDATE auth_authority_callers SET account_delete_allowed=true, book_delete_allowed=false WHERE caller_id='core-api'")
        assertFalse(f.service.execute(bookDelete).active)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf(
                "delegation" to accountToken, "expectedActor" to accountDelete.expectedActor, "checkId" to accountDelete.checkId,
            ))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, response.status)
            assertEquals("no-store", response.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(response.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(accountDelete.checkId, receipt["checkId"])
            assertEquals(hash(accountToken), receipt["tokenSha256"])
            assertEquals("1", receipt["sub"])
            assertEquals("core-api", receipt["actor"])
            assertEquals("refinvest:trading-review:account-book:v1", receipt["aud"])
            assertEquals("trading-review:owner:accounts:delete", receipt["scope"])
            assertEquals("2", receipt["policyRevision"])
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(accountDelete).active)
    }

    @Test
    fun `Account deletion Member fence serializes with changes in both commit orders`() = fixture { f ->
        MemberFenceChecks.ACCOUNT_DELETE.verifyCommitOrders(f.source)
    }

    @Test
    fun `Account deletion holds the current caller grant until the admission transaction ends`() = fixture { f ->
        MemberFenceChecks.ACCOUNT_DELETE.verifyCallerGrantFence(f.source)
    }

    @Test
    fun `Account deletion fence grants only explicit execution without Auth table privileges`() = fixture { f ->
        MemberFenceChecks.ACCOUNT_DELETE.verifyRoleBoundary(f.source)
    }

    @Test
    fun `Import artifact upload binds a dedicated grant and the HTTP Member receipt`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val clock = Clock.systemUTC()
        val upload = IssueImportArtifactUploadDelegationService(member, signer, clock).execute().compactToken
        val otherTokens = listOf(
            IssueImportCreateDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionGetDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionListDelegationService(member, signer, clock).execute().compactToken,
        )
        fun command(token: String) = CheckMemberAuthorityCommand(token, "core-api", "a".repeat(32))
        val request = command(upload)
        val others = otherTokens.map(::command)

        assertFalse(f.service.execute(request).active)
        f.tx.executeWithoutResult {
            assertEquals(1, f.jdbc.update(
                """UPDATE auth_authority_callers
                   SET import_create_allowed=true, import_session_get_allowed=true, import_session_list_allowed=true,
                       revision=revision+1
                   WHERE caller_id='core-api' AND revision=2""".trimIndent(),
            ))
        }
        others.forEach { assertTrue(f.service.execute(it).active) }
        assertFalse(f.service.execute(request).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN import_artifact_upload_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(request) }
        others.forEach { assertTrue(f.service.execute(it).active) }
        val upgrade = requireNotNull(
            javaClass.getResource("/sql/member-authority-import-artifact-upload-permission-candidate.sql"),
        ).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(request).active)
        f.tx.executeWithoutResult {
            assertEquals(1, f.jdbc.update(
                """UPDATE auth_authority_callers
                   SET import_artifact_upload_allowed=true, import_create_allowed=false, import_session_get_allowed=false,
                       import_session_list_allowed=false, revision=revision+1
                   WHERE caller_id='core-api' AND revision=3""".trimIndent(),
            ))
        }
        others.forEach { assertFalse(f.service.execute(it).active) }

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(
                mapOf("delegation" to upload, "expectedActor" to request.expectedActor, "checkId" to request.checkId),
            )
            val raw = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, raw.status)
            assertEquals("no-store", raw.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(raw.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(request.checkId, receipt["checkId"])
            assertEquals(hash(upload), receipt["tokenSha256"])
            assertEquals("1", receipt["sub"])
            assertEquals("core-api", receipt["actor"])
            assertEquals("refinvest:trading-review:import:v1", receipt["aud"])
            assertEquals("trading-review:import:upload", receipt["scope"])
            assertEquals("2", receipt["policyRevision"])
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(request).active)
    }

    @Test
    fun `Import artifact upload Member lock serializes both commit orders`() = fixture { f ->
        MemberFenceChecks.UPLOAD.verifyCommitOrders(f.source)
    }

    @Test
    fun `Import artifact upload Member lock requires EXECUTE without Auth table grants`() = fixture { f ->
        MemberFenceChecks.UPLOAD.verifyRoleBoundary(f.source)
    }

    @Test
    fun `Raw-only deletion has a separate default deny grant and a bound authority response`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val clock = Clock.systemUTC()
        val delete = IssueImportArtifactDeleteDelegationService(member, signer, clock).execute().compactToken
        val otherTokens = listOf(
            IssueImportArtifactUploadDelegationService(member, signer, clock).execute().compactToken,
            IssueImportCreateDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionGetDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionListDelegationService(member, signer, clock).execute().compactToken,
            IssueAccountDeleteDelegationService(member, signer, clock).execute().compactToken,
            signer.sign(OwnerQueryDelegationPayload(
                MemberId(1), "book-delete-jti", Instant.ofEpochSecond(clock.instant().epochSecond),
                OwnerQueryDelegationProfile.BOOK_DELETE,
            )),
        )
        fun command(token: String) = CheckMemberAuthorityCommand(token, "core-api", "a".repeat(32))
        val request = command(delete)
        val others = otherTokens.map(::command)
        val otherGrants = "import_artifact_upload_allowed=true, import_create_allowed=true, import_session_get_allowed=true, " +
            "import_session_list_allowed=true, account_delete_allowed=true, book_delete_allowed=true"
        val noOtherGrants = otherGrants.replace("=true", "=false")

        // Every other grant, including the same-audience Upload and the Account/Book deletions, cannot stand in for it.
        assertFalse(f.service.execute(request).active)
        f.jdbc.update("UPDATE auth_authority_callers SET $otherGrants WHERE caller_id='core-api'")
        others.forEach { assertTrue(f.service.execute(it).active) }
        assertFalse(f.service.execute(request).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN artifact_delete_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(request) }
        others.forEach { assertTrue(f.service.execute(it).active) }
        val upgrade = requireNotNull(
            javaClass.getResource("/sql/member-authority-source-artifact-delete-permission-candidate.sql"),
        ).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(request).active)

        // The new grant alone allows only this scope.
        f.jdbc.update("UPDATE auth_authority_callers SET $noOtherGrants, artifact_delete_allowed=true WHERE caller_id='core-api'")
        others.forEach { assertFalse(f.service.execute(it).active) }
        assertTrue(f.service.execute(request).active)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf(
                "delegation" to delete, "expectedActor" to request.expectedActor, "checkId" to request.checkId,
            ))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, response.status)
            assertEquals("no-store", response.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(response.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(request.checkId, receipt["checkId"])
            assertEquals(hash(delete), receipt["tokenSha256"])
            assertEquals("1", receipt["sub"])
            assertEquals("core-api", receipt["actor"])
            assertEquals("refinvest:trading-review:import:v1", receipt["aud"])
            assertEquals("trading-review:import:artifact:delete", receipt["scope"])
            assertEquals("2", receipt["policyRevision"])
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(request).active)
    }

    @Test
    fun `Raw-only deletion Member fence serializes with changes in both commit orders`() = fixture { f ->
        MemberFenceChecks.SOURCE_ARTIFACT_DELETE.verifyCommitOrders(f.source)
    }

    @Test
    fun `Raw-only deletion holds the current caller grant until the admission transaction ends`() = fixture { f ->
        MemberFenceChecks.SOURCE_ARTIFACT_DELETE.verifyCallerGrantFence(f.source)
    }

    @Test
    fun `Raw-only deletion fence grants only explicit execution without Auth table privileges`() = fixture { f ->
        MemberFenceChecks.SOURCE_ARTIFACT_DELETE.verifyRoleBoundary(f.source)
    }

    @Test
    fun `Import validate has a separate default deny grant and a bound authority response`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val clock = Clock.systemUTC()
        val validate = IssueImportValidateDelegationService(member, signer, clock).execute().compactToken
        val otherTokens = listOf(
            IssueImportArtifactDeleteDelegationService(member, signer, clock).execute().compactToken,
            IssueImportArtifactUploadDelegationService(member, signer, clock).execute().compactToken,
            IssueImportCreateDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionGetDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionListDelegationService(member, signer, clock).execute().compactToken,
            IssueAccountDeleteDelegationService(member, signer, clock).execute().compactToken,
            signer.sign(OwnerQueryDelegationPayload(
                MemberId(1), "book-delete-jti", Instant.ofEpochSecond(clock.instant().epochSecond),
                OwnerQueryDelegationProfile.BOOK_DELETE,
            )),
        )
        fun command(token: String) = CheckMemberAuthorityCommand(token, "core-api", "a".repeat(32))
        val request = command(validate)
        val others = otherTokens.map(::command)
        val otherGrants = "artifact_delete_allowed=true, import_artifact_upload_allowed=true, import_create_allowed=true, " +
            "import_session_get_allowed=true, import_session_list_allowed=true, account_delete_allowed=true, book_delete_allowed=true"
        val noOtherGrants = otherGrants.replace("=true", "=false")

        // Every other grant, including the same-audience Raw-only deletion, Upload and the Account/Book deletions,
        // cannot stand in for it.
        assertFalse(f.service.execute(request).active)
        f.jdbc.update("UPDATE auth_authority_callers SET $otherGrants WHERE caller_id='core-api'")
        others.forEach { assertTrue(f.service.execute(it).active) }
        assertFalse(f.service.execute(request).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN import_validate_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(request) }
        others.forEach { assertTrue(f.service.execute(it).active) }
        val upgrade = requireNotNull(
            javaClass.getResource("/sql/member-authority-import-validate-permission-candidate.sql"),
        ).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(request).active)

        // The new grant alone allows only this scope, in the other direction as well.
        f.jdbc.update("UPDATE auth_authority_callers SET $noOtherGrants, import_validate_allowed=true WHERE caller_id='core-api'")
        others.forEach { assertFalse(f.service.execute(it).active) }
        assertTrue(f.service.execute(request).active)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf(
                "delegation" to validate, "expectedActor" to request.expectedActor, "checkId" to request.checkId,
            ))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, response.status)
            assertEquals("no-store", response.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(response.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(request.checkId, receipt["checkId"])
            assertEquals(hash(validate), receipt["tokenSha256"])
            assertEquals("1", receipt["sub"])
            assertEquals("core-api", receipt["actor"])
            assertEquals("refinvest:trading-review:import:v1", receipt["aud"])
            assertEquals("trading-review:import:validate", receipt["scope"])
            assertEquals("2", receipt["policyRevision"])
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(request).active)
    }

    @Test
    fun `Import validate Member fence serializes with changes in both commit orders`() = fixture { f ->
        MemberFenceChecks.IMPORT_VALIDATE.verifyCommitOrders(f.source)
    }

    @Test
    fun `Import validate holds the current caller grant until the admission transaction ends`() = fixture { f ->
        MemberFenceChecks.IMPORT_VALIDATE.verifyCallerGrantFence(f.source)
    }

    @Test
    fun `Import validate fence grants only explicit execution without Auth table privileges`() = fixture { f ->
        MemberFenceChecks.IMPORT_VALIDATE.verifyRoleBoundary(f.source)
    }

    @Test
    fun `Import validate fence reads its own grant and no other operation grant opens it`() = fixture { f ->
        fun resource(name: String) = requireNotNull(javaClass.getResource("/sql/member-authority-$name-candidate.sql")).readText()
        f.tx.executeWithoutResult {
            f.jdbc.execute(resource("import-validate"))
            f.jdbc.execute(resource("source-artifact-delete"))
        }
        fun validate() = f.jdbc.queryForObject("SELECT lock_trading_import_validate_member(1, 2)", Boolean::class.javaObjectType)
        fun rawDelete() = f.jdbc.queryForObject("SELECT lock_trading_source_artifact_delete_member(1, 2)", Boolean::class.javaObjectType)

        // Default deny: every other grant, including the Raw-only deletion grant, leaves the function false.
        f.jdbc.update("UPDATE auth_authority_callers SET artifact_delete_allowed=true, import_artifact_upload_allowed=true, " +
            "import_create_allowed=true, import_session_get_allowed=true, import_session_list_allowed=true, " +
            "account_delete_allowed=true, book_delete_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, rawDelete())
        assertEquals(false, validate())

        // The validate grant alone allows only validation, not Raw-only deletion.
        f.jdbc.update("UPDATE auth_authority_callers SET artifact_delete_allowed=false, import_artifact_upload_allowed=false, " +
            "import_create_allowed=false, import_session_get_allowed=false, import_session_list_allowed=false, " +
            "account_delete_allowed=false, book_delete_allowed=false, import_validate_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, validate())
        assertEquals(false, rawDelete())

        // Caller state is read on every call: revocation, a disabled core-api and a disabled Go authority are explicit denials.
        f.jdbc.update("UPDATE auth_authority_callers SET import_validate_allowed=false WHERE caller_id='core-api'")
        assertEquals(false, validate())
        f.jdbc.update("UPDATE auth_authority_callers SET import_validate_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, validate())
        f.jdbc.update("UPDATE auth_authority_callers SET ingress=false WHERE caller_id='core-api'")
        assertEquals(false, validate())
        f.jdbc.update("UPDATE auth_authority_callers SET ingress=true WHERE caller_id='core-api'")
        f.jdbc.update("UPDATE auth_authority_callers SET authority=false WHERE caller_id='trading-review-api'")
        assertEquals(false, validate())
        f.jdbc.update("UPDATE auth_authority_callers SET authority=true WHERE caller_id='trading-review-api'")
        assertEquals(true, validate())

        // Unknown revision, unknown Member and invalid arguments cannot be decided and never allow.
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_validate_member(1, 1)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_validate_member(999, 2)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_validate_member(0, 2)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_validate_member(1, 0)", Boolean::class.javaObjectType))
        f.jdbc.update("UPDATE auth_authority_policy SET ready=false WHERE singleton=1")
        assertNull(validate())
    }

    @Test
    fun `Import retry has a separate default deny grant and a bound authority response`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val clock = Clock.systemUTC()
        val retry = IssueImportRetryDelegationService(member, signer, clock).execute().compactToken
        val otherTokens = listOf(
            IssueImportValidateDelegationService(member, signer, clock).execute().compactToken,
            IssueImportArtifactDeleteDelegationService(member, signer, clock).execute().compactToken,
            IssueImportArtifactUploadDelegationService(member, signer, clock).execute().compactToken,
            IssueImportCreateDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionGetDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionListDelegationService(member, signer, clock).execute().compactToken,
            IssueAccountDeleteDelegationService(member, signer, clock).execute().compactToken,
            signer.sign(OwnerQueryDelegationPayload(
                MemberId(1), "book-delete-jti", Instant.ofEpochSecond(clock.instant().epochSecond),
                OwnerQueryDelegationProfile.BOOK_DELETE,
            )),
        )
        fun command(token: String) = CheckMemberAuthorityCommand(token, "core-api", "a".repeat(32))
        val request = command(retry)
        val others = otherTokens.map(::command)
        val otherGrants = "import_validate_allowed=true, artifact_delete_allowed=true, import_artifact_upload_allowed=true, import_create_allowed=true, " +
            "import_session_get_allowed=true, import_session_list_allowed=true, account_delete_allowed=true, book_delete_allowed=true"
        val noOtherGrants = otherGrants.replace("=true", "=false")

        // Every other grant, including the same-audience validation, Raw-only deletion, Upload and the Account/Book deletions,
        // cannot stand in for it.
        assertFalse(f.service.execute(request).active)
        f.jdbc.update("UPDATE auth_authority_callers SET $otherGrants WHERE caller_id='core-api'")
        others.forEach { assertTrue(f.service.execute(it).active) }
        assertFalse(f.service.execute(request).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN import_retry_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(request) }
        others.forEach { assertTrue(f.service.execute(it).active) }
        val upgrade = requireNotNull(
            javaClass.getResource("/sql/member-authority-import-retry-permission-candidate.sql"),
        ).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(request).active)

        // The new grant alone allows only this scope, in the other direction as well.
        f.jdbc.update("UPDATE auth_authority_callers SET $noOtherGrants, import_retry_allowed=true WHERE caller_id='core-api'")
        others.forEach { assertFalse(f.service.execute(it).active) }
        assertTrue(f.service.execute(request).active)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf(
                "delegation" to retry, "expectedActor" to request.expectedActor, "checkId" to request.checkId,
            ))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, response.status)
            assertEquals("no-store", response.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(response.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(request.checkId, receipt["checkId"])
            assertEquals(hash(retry), receipt["tokenSha256"])
            assertEquals("1", receipt["sub"])
            assertEquals("core-api", receipt["actor"])
            assertEquals("refinvest:trading-review:import:v1", receipt["aud"])
            assertEquals("trading-review:import:retry", receipt["scope"])
            assertEquals("2", receipt["policyRevision"])
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(request).active)
    }

    @Test
    fun `Import retry Member fence serializes with changes in both commit orders`() = fixture { f ->
        MemberFenceChecks.IMPORT_RETRY.verifyCommitOrders(f.source)
    }

    @Test
    fun `Import retry holds the current caller grant until the admission transaction ends`() = fixture { f ->
        MemberFenceChecks.IMPORT_RETRY.verifyCallerGrantFence(f.source)
    }

    @Test
    fun `Import retry fence grants only explicit execution without Auth table privileges`() = fixture { f ->
        MemberFenceChecks.IMPORT_RETRY.verifyRoleBoundary(f.source)
    }

    @Test
    fun `Import retry fence reads its own grant and no other operation grant opens it`() = fixture { f ->
        fun resource(name: String) = requireNotNull(javaClass.getResource("/sql/member-authority-$name-candidate.sql")).readText()
        f.tx.executeWithoutResult {
            f.jdbc.execute(resource("import-retry"))
            f.jdbc.execute(resource("import-validate"))
        }
        fun retry() = f.jdbc.queryForObject("SELECT lock_trading_import_retry_member(1, 2)", Boolean::class.javaObjectType)
        fun validate() = f.jdbc.queryForObject("SELECT lock_trading_import_validate_member(1, 2)", Boolean::class.javaObjectType)

        // Default deny: every other grant, including the validate grant, leaves the function false.
        f.jdbc.update("UPDATE auth_authority_callers SET import_validate_allowed=true, artifact_delete_allowed=true, import_artifact_upload_allowed=true, " +
            "import_create_allowed=true, import_session_get_allowed=true, import_session_list_allowed=true, " +
            "account_delete_allowed=true, book_delete_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, validate())
        assertEquals(false, retry())

        // The retry grant alone allows only the retry, not a validation.
        f.jdbc.update("UPDATE auth_authority_callers SET import_validate_allowed=false, artifact_delete_allowed=false, import_artifact_upload_allowed=false, " +
            "import_create_allowed=false, import_session_get_allowed=false, import_session_list_allowed=false, " +
            "account_delete_allowed=false, book_delete_allowed=false, import_retry_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, retry())
        assertEquals(false, validate())

        // Caller state is read on every call: revocation, a disabled core-api and a disabled Go authority are explicit denials.
        f.jdbc.update("UPDATE auth_authority_callers SET import_retry_allowed=false WHERE caller_id='core-api'")
        assertEquals(false, retry())
        f.jdbc.update("UPDATE auth_authority_callers SET import_retry_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, retry())
        f.jdbc.update("UPDATE auth_authority_callers SET ingress=false WHERE caller_id='core-api'")
        assertEquals(false, retry())
        f.jdbc.update("UPDATE auth_authority_callers SET ingress=true WHERE caller_id='core-api'")
        f.jdbc.update("UPDATE auth_authority_callers SET authority=false WHERE caller_id='trading-review-api'")
        assertEquals(false, retry())
        f.jdbc.update("UPDATE auth_authority_callers SET authority=true WHERE caller_id='trading-review-api'")
        assertEquals(true, retry())

        // Unknown revision, unknown Member and invalid arguments cannot be decided and never allow.
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_retry_member(1, 1)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_retry_member(999, 2)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_retry_member(0, 2)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_retry_member(1, 0)", Boolean::class.javaObjectType))
        f.jdbc.update("UPDATE auth_authority_policy SET ready=false WHERE singleton=1")
        assertNull(retry())
    }

    @Test
    fun `ImportSession deletion has a separate default deny grant and a bound authority response`() = fixture { f ->
        val member = CurrentMemberIdProvider { MemberId(1) }
        val clock = Clock.systemUTC()
        val delete = IssueImportSessionDeleteDelegationService(member, signer, clock).execute().compactToken
        val otherTokens = listOf(
            IssueImportValidateDelegationService(member, signer, clock).execute().compactToken,
            IssueImportArtifactDeleteDelegationService(member, signer, clock).execute().compactToken,
            IssueImportArtifactUploadDelegationService(member, signer, clock).execute().compactToken,
            IssueImportCreateDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionGetDelegationService(member, signer, clock).execute().compactToken,
            IssueImportSessionListDelegationService(member, signer, clock).execute().compactToken,
            IssueAccountDeleteDelegationService(member, signer, clock).execute().compactToken,
            signer.sign(OwnerQueryDelegationPayload(
                MemberId(1), "book-delete-jti", Instant.ofEpochSecond(clock.instant().epochSecond),
                OwnerQueryDelegationProfile.BOOK_DELETE,
            )),
        )
        fun command(token: String) = CheckMemberAuthorityCommand(token, "core-api", "a".repeat(32))
        val request = command(delete)
        val others = otherTokens.map(::command)
        val otherGrants = "import_validate_allowed=true, artifact_delete_allowed=true, import_artifact_upload_allowed=true, " +
            "import_create_allowed=true, import_session_get_allowed=true, import_session_list_allowed=true, account_delete_allowed=true, book_delete_allowed=true"
        val noOtherGrants = otherGrants.replace("=true", "=false")

        // Every other grant, including the same-audience validation, Raw-only deletion and Upload and the Account/Book
        // deletions, cannot stand in for it.
        assertFalse(f.service.execute(request).active)
        f.jdbc.update("UPDATE auth_authority_callers SET $otherGrants WHERE caller_id='core-api'")
        others.forEach { assertTrue(f.service.execute(it).active) }
        assertFalse(f.service.execute(request).active)

        f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN import_session_delete_allowed")
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(request) }
        others.forEach { assertTrue(f.service.execute(it).active) }
        val upgrade = requireNotNull(
            javaClass.getResource("/sql/member-authority-import-session-delete-permission-candidate.sql"),
        ).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(upgrade) }
        assertFalse(f.service.execute(request).active)

        // The new grant alone allows only this scope, in the other direction as well.
        f.jdbc.update("UPDATE auth_authority_callers SET $noOtherGrants, import_session_delete_allowed=true WHERE caller_id='core-api'")
        others.forEach { assertFalse(f.service.execute(it).active) }
        assertTrue(f.service.execute(request).active)

        f.http().use { h ->
            val body = h.mapper.writeValueAsString(mapOf(
                "delegation" to delete, "expectedActor" to request.expectedActor, "checkId" to request.checkId,
            ))
            val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                .contentType("application/json").content(body)).andReturn().response
            assertEquals(200, response.status)
            assertEquals("no-store", response.getHeader("Cache-Control"))
            val receipt = h.mapper.readValue(response.contentAsString, Map::class.java)
            assertEquals(true, receipt["active"])
            assertEquals(request.checkId, receipt["checkId"])
            assertEquals(hash(delete), receipt["tokenSha256"])
            assertEquals("1", receipt["sub"])
            assertEquals("core-api", receipt["actor"])
            assertEquals("refinvest:trading-review:import:v1", receipt["aud"])
            assertEquals("trading-review:import:session:delete", receipt["scope"])
            assertEquals("2", receipt["policyRevision"])
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertFalse(f.service.execute(request).active)
    }

    @Test
    fun `ImportSession deletion Member fence serializes with changes in both commit orders`() = fixture { f ->
        MemberFenceChecks.IMPORT_SESSION_DELETE.verifyCommitOrders(f.source)
    }

    @Test
    fun `ImportSession deletion holds the current caller grant until the admission transaction ends`() = fixture { f ->
        MemberFenceChecks.IMPORT_SESSION_DELETE.verifyCallerGrantFence(f.source)
    }

    @Test
    fun `ImportSession deletion fence grants only explicit execution without Auth table privileges`() = fixture { f ->
        MemberFenceChecks.IMPORT_SESSION_DELETE.verifyRoleBoundary(f.source)
    }

    @Test
    fun `ImportSession deletion fence reads its own grant and no other operation grant opens it`() = fixture { f ->
        fun resource(name: String) = requireNotNull(javaClass.getResource("/sql/member-authority-$name-candidate.sql")).readText()
        f.tx.executeWithoutResult {
            f.jdbc.execute(resource("import-session-delete"))
            f.jdbc.execute(resource("source-artifact-delete"))
        }
        fun sessionDelete() =
            f.jdbc.queryForObject("SELECT lock_trading_import_session_delete_member(1, 2)", Boolean::class.javaObjectType)
        fun rawDelete() = f.jdbc.queryForObject("SELECT lock_trading_source_artifact_delete_member(1, 2)", Boolean::class.javaObjectType)

        // Default deny: every other grant, including the Raw-only deletion grant, leaves the function false.
        f.jdbc.update("UPDATE auth_authority_callers SET import_validate_allowed=true, artifact_delete_allowed=true, " +
            "import_artifact_upload_allowed=true, " +
            "import_create_allowed=true, import_session_get_allowed=true, import_session_list_allowed=true, " +
            "account_delete_allowed=true, book_delete_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, rawDelete())
        assertEquals(false, sessionDelete())

        // This grant alone allows only ImportSession deletion, not Raw-only deletion.
        f.jdbc.update("UPDATE auth_authority_callers SET import_validate_allowed=false, artifact_delete_allowed=false, " +
            "import_artifact_upload_allowed=false, " +
            "import_create_allowed=false, import_session_get_allowed=false, import_session_list_allowed=false, " +
            "account_delete_allowed=false, book_delete_allowed=false, import_session_delete_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, sessionDelete())
        assertEquals(false, rawDelete())

        // Caller state is read on every call: revocation, a disabled core-api and a disabled Go authority are explicit denials.
        f.jdbc.update("UPDATE auth_authority_callers SET import_session_delete_allowed=false WHERE caller_id='core-api'")
        assertEquals(false, sessionDelete())
        f.jdbc.update("UPDATE auth_authority_callers SET import_session_delete_allowed=true WHERE caller_id='core-api'")
        assertEquals(true, sessionDelete())
        f.jdbc.update("UPDATE auth_authority_callers SET ingress=false WHERE caller_id='core-api'")
        assertEquals(false, sessionDelete())
        f.jdbc.update("UPDATE auth_authority_callers SET ingress=true WHERE caller_id='core-api'")
        f.jdbc.update("UPDATE auth_authority_callers SET authority=false WHERE caller_id='trading-review-api'")
        assertEquals(false, sessionDelete())
        f.jdbc.update("UPDATE auth_authority_callers SET authority=true WHERE caller_id='trading-review-api'")
        assertEquals(true, sessionDelete())

        // Unknown revision, unknown Member and invalid arguments cannot be decided and never allow.
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_session_delete_member(1, 1)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_session_delete_member(999, 2)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_session_delete_member(0, 2)", Boolean::class.javaObjectType))
        assertNull(f.jdbc.queryForObject("SELECT lock_trading_import_session_delete_member(1, 0)", Boolean::class.javaObjectType))
        f.jdbc.update("UPDATE auth_authority_policy SET ready=false WHERE singleton=1")
        assertNull(sessionDelete())
    }

    private val analysisGrants = OwnerQueryDelegationProfile.entries.filter { it.name.startsWith("ANALYSIS_") }
        .associateWith { it.name.lowercase() + "_allowed" }

    @Test
    fun `each analysis operation has a separate default deny grant and a bound authority response`() = fixture { f ->
        assertEquals(9, analysisGrants.size)
        val clock = Clock.systemUTC()
        val commands = OwnerQueryDelegationProfile.entries.associateWith { profile ->
            CheckMemberAuthorityCommand(signer.sign(OwnerQueryDelegationPayload(MemberId(1), "analysis-" + profile.name.lowercase().replace('_', '-'),
                Instant.ofEpochSecond(clock.instant().epochSecond), profile)), "core-api", "a".repeat(32))
        }
        fun allowed() = commands.filterValues { f.service.execute(it).active }.keys
        fun set(columns: Collection<String>, value: Boolean) = f.jdbc.update(
            "UPDATE auth_authority_callers SET ${columns.joinToString { "$it=$value" }} WHERE caller_id='core-api'")
        val before = allowed()
        assertTrue(before.none { it in analysisGrants })

        // Every other grant together opens no analysis operation.
        val columns = f.jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema=current_schema() " +
            "AND table_name='auth_authority_callers' AND column_name LIKE '%allowed'", String::class.java).filterNotNull()
        val others = columns - analysisGrants.values.toSet()
        assertEquals(columns.size - analysisGrants.size, others.size)
        set(others, true)
        val opened = allowed()
        assertEquals(OwnerQueryDelegationProfile.entries.toSet() - analysisGrants.keys, opened)
        set(others, false)

        // One grant opens its own operation only.
        for ((profile, column) in analysisGrants) {
            set(listOf(column), true)
            assertEquals(before + profile, allowed(), column)
            set(listOf(column), false)
        }

        // A database without the new columns cannot decide these operations and still decides the others.
        analysisGrants.values.forEach { f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN $it") }
        for ((profile, command) in commands) {
            if (profile in analysisGrants) assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(command) }
            else assertEquals(profile in before, f.service.execute(command).active, profile.name)
        }
        fun install(name: String) = f.tx.executeWithoutResult {
            f.jdbc.execute(requireNotNull(javaClass.getResource("/sql/member-authority-$name-permission-candidate.sql")).readText())
        }
        // The evidence column came later (ADR-108): a database with only the first eight still decides those.
        install("analysis")
        val evidence = OwnerQueryDelegationProfile.ANALYSIS_REVIEW_UNIT_EVIDENCE_READ
        for ((profile, command) in commands - evidence) assertEquals(profile in before, f.service.execute(command).active, profile.name)
        assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(commands.getValue(evidence)) }
        install("analysis-review-unit-evidence")
        assertEquals(before, allowed())

        set(analysisGrants.values, true)
        f.http().use { h ->
            for ((profile, _) in analysisGrants) {
                val command = commands.getValue(profile)
                val body = h.mapper.writeValueAsString(mapOf(
                    "delegation" to command.delegation, "expectedActor" to command.expectedActor, "checkId" to command.checkId,
                ))
                val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                    .contentType("application/json").content(body)).andReturn().response
                assertEquals(200, response.status)
                val receipt = h.mapper.readValue(response.contentAsString, Map::class.java)
                assertEquals(true, receipt["active"])
                assertEquals(hash(command.delegation), receipt["tokenSha256"])
                assertEquals("refinvest:trading-review:analysis:v1", receipt["aud"])
                assertEquals(profile.scope, receipt["scope"])
                assertEquals("2", receipt["policyRevision"])
            }
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertTrue(allowed().none { it in analysisGrants })
    }

    @Test
    fun `each LedgerRevision read has a separate default deny grant and a bound authority response`() = fixture { f ->
        val grants = mapOf(OwnerQueryDelegationProfile.LEDGER_REVISION_READ to "ledger_revision_read_allowed",
            OwnerQueryDelegationProfile.LEDGER_REVISIONS_LIST to "ledger_revisions_list_allowed")
        val clock = Clock.systemUTC()
        val commands = OwnerQueryDelegationProfile.entries.associateWith { profile ->
            CheckMemberAuthorityCommand(signer.sign(OwnerQueryDelegationPayload(MemberId(1), "ledger-" + profile.name.lowercase().replace('_', '-'),
                Instant.ofEpochSecond(clock.instant().epochSecond), profile)), "core-api", "b".repeat(32))
        }
        fun allowed() = commands.filterValues { f.service.execute(it).active }.keys
        fun set(columns: Collection<String>, value: Boolean) = f.jdbc.update(
            "UPDATE auth_authority_callers SET ${columns.joinToString { "$it=$value" }} WHERE caller_id='core-api'")
        val before = allowed()
        assertTrue(before.none { it in grants })

        // Every other grant together opens neither read, and one grant opens its own read only.
        val others = f.jdbc.queryForList("SELECT column_name FROM information_schema.columns WHERE table_schema=current_schema() " +
            "AND table_name='auth_authority_callers' AND column_name LIKE '%allowed'", String::class.java).filterNotNull() - grants.values.toSet()
        set(others, true)
        assertEquals(OwnerQueryDelegationProfile.entries.toSet() - grants.keys, allowed())
        set(others, false)
        for ((profile, column) in grants) {
            set(listOf(column), true)
            assertEquals(before + profile, allowed(), column)
            set(listOf(column), false)
        }

        // A database without the new columns cannot decide the two reads and still decides the others.
        grants.values.forEach { f.jdbc.execute("ALTER TABLE auth_authority_callers DROP COLUMN $it") }
        for ((profile, command) in commands) {
            if (profile in grants) assertFailsWith<MemberAuthorityUnavailableException> { f.service.execute(command) }
            else assertEquals(profile in before, f.service.execute(command).active, profile.name)
        }
        f.tx.executeWithoutResult {
            f.jdbc.execute(requireNotNull(javaClass.getResource("/sql/member-authority-ledger-revision-permission-candidate.sql")).readText())
        }
        assertEquals(before, allowed())

        set(grants.values, true)
        f.http().use { h ->
            for (profile in grants.keys) {
                val command = commands.getValue(profile)
                val body = h.mapper.writeValueAsString(mapOf(
                    "delegation" to command.delegation, "expectedActor" to command.expectedActor, "checkId" to command.checkId,
                ))
                val response = h.mvc.perform(post(PATH).header("Authorization", "Bearer $CREDENTIAL")
                    .contentType("application/json").content(body)).andReturn().response
                assertEquals(200, response.status)
                val receipt = h.mapper.readValue(response.contentAsString, Map::class.java)
                assertEquals(true, receipt["active"])
                assertEquals("refinvest:trading-review:ledger:v1", receipt["aud"])
                assertEquals(profile.scope, receipt["scope"])
            }
        }
        f.tx.executeWithoutResult { assertTrue(f.store.setMemberAllowed(MemberId(1), 2, false)) }
        assertTrue(allowed().none { it in grants })
    }

    @Test
    fun `analysis admission Member fence serializes with changes in both commit orders`() = fixture { f ->
        MemberFenceChecks.ANALYSIS_ADMIT.verifyCommitOrders(f.source)
    }

    @Test
    fun `analysis admission holds the current caller grant until the admission transaction ends`() = fixture { f ->
        MemberFenceChecks.ANALYSIS_ADMIT.verifyCallerGrantFence(f.source)
    }

    @Test
    fun `analysis admission fence grants only explicit execution without Auth table privileges`() = fixture { f ->
        MemberFenceChecks.ANALYSIS_ADMIT.verifyRoleBoundary(f.source)
    }

    @Test
    fun `analysis admission fence reads its own grant and the current state of both callers`() = fixture { f ->
        val ddl = requireNotNull(javaClass.getResource("/sql/member-authority-analysis-admit-candidate.sql")).readText()
        f.tx.executeWithoutResult { f.jdbc.execute(ddl) }
        fun admit(member: Long = 1, revision: Long = 2) = f.jdbc.queryForObject(
            "SELECT lock_trading_analysis_admit_member($member, $revision)", Boolean::class.javaObjectType)
        fun caller(id: String, change: String) = assertEquals(1, f.jdbc.update("UPDATE auth_authority_callers SET $change WHERE caller_id='$id'"))

        // The seven reads do not open admission.
        for (column in analysisGrants.values - "analysis_admit_allowed") caller("core-api", "$column=true")
        assertEquals(false, admit())
        caller("core-api", "import_validate_allowed=true")
        assertEquals(false, admit())
        for (column in analysisGrants.values - "analysis_admit_allowed") caller("core-api", "$column=false")
        caller("core-api", "import_validate_allowed=false, analysis_admit_allowed=true")
        assertEquals(true, admit())

        for ((id, column) in listOf("core-api" to "analysis_admit_allowed", "core-api" to "ingress", "trading-review-api" to "authority")) {
            caller(id, "$column=false")
            assertEquals(false, admit(), column)
            caller(id, "$column=true")
            assertEquals(true, admit(), column)
        }

        // An unknown revision, Member or argument and a policy that is not ready cannot be decided and never allow.
        assertNull(admit(revision = 1))
        assertNull(admit(member = 999))
        assertNull(admit(member = 0))
        assertNull(admit(revision = 0))
        f.jdbc.update("UPDATE auth_authority_policy SET ready=false WHERE singleton=1")
        assertNull(admit())
    }

    private class Fixture(val source: HikariDataSource, private val schema: String) {
        val jdbc = JdbcTemplate(source)
        val tx = TransactionTemplate(DataSourceTransactionManager(source))
        val store = JdbcMemberAuthorityControlStore(source)
        val reader = JdbcMemberAuthorityReader(source, 2)
        val reads = AtomicInteger()
        val verifier = NimbusAuthorityDelegationVerifier(mapOf((ISSUER to "k1") to (pair.public as RSAPublicKey)))
        val service = CheckMemberAuthorityService(verifier, MemberAuthorityReader { reads.incrementAndGet(); reader.check(it) }, Clock.systemUTC())

        init {
            jdbc.execute("CREATE TABLE members(id BIGINT PRIMARY KEY,role VARCHAR(16) NOT NULL)")
            val ddl = requireNotNull(javaClass.getResourceAsStream("/sql/member-authority-candidate.sql")).use { String(it.readAllBytes(), Charsets.UTF_8) }
            ddl.split(';').filter { it.isNotBlank() }.forEach(jdbc::execute)
            jdbc.update("INSERT INTO auth_authority_policy VALUES(1,1,true)")
            jdbc.update("INSERT INTO members VALUES(1,'MEMBER')")
            tx.execute {
                store.registerMember(MemberId(1)); store.setMemberAllowed(MemberId(1), 1, true)
                store.registerCaller("core-api", true, false); store.setCallerEnabled("core-api", 1, true)
                store.registerCaller("trading-review-api", false, true); store.setCallerEnabled("trading-review-api", 1, true)
                store.registerKey(ISSUER, "k1"); store.setKeyEnabled(ISSUER, "k1", 1, true)
            }
        }

        fun command(member: Long = 1, tokenId: String = JTI, at: Instant = Instant.ofEpochSecond(Instant.now().epochSecond)): CheckMemberAuthorityCommand =
            CheckMemberAuthorityCommand(signer.sign(OwnerQueryDelegationPayload(MemberId(member), tokenId, Instant.ofEpochSecond(at.epochSecond))), "core-api", "0".repeat(32))


        fun bookCommand(tokenId: String = JTI) = CheckMemberAuthorityCommand(
            signer.sign(OwnerQueryDelegationPayload(MemberId(1), tokenId,
                Instant.ofEpochSecond(Instant.now().epochSecond), OwnerQueryDelegationProfile.BOOK_LIST)),
            "core-api", "0".repeat(32),
        )

        fun check(member: Long = 1, tokenId: String = JTI) = service.execute(command(member, tokenId))
        fun http() = MemberAuthorityHttpFixture(service, AuthenticateAuthorityCallerService(OpaqueAuthorityCredentialVerifier(listOf(CREDENTIAL))))
        fun body(h: MemberAuthorityHttpFixture): String {
            val command = command()
            return h.mapper.writeValueAsString(mapOf("delegation" to command.delegation, "expectedActor" to command.expectedActor, "checkId" to command.checkId))
        }
        fun otherSource() = dataSource(schema)
    }

    private fun fixture(test: (Fixture) -> Unit) {
        val url = requireNotNull(System.getenv("AUTH_TEST_JDBC_URL"))
        val uri = URI(url.removePrefix("jdbc:"))
        check(uri.host in setOf("localhost", "127.0.0.1", "[::1]") && uri.path == "/refinvest_integration")
        val schema = "member_authority_test_" + UUID.randomUUID().toString().replace("-", "")
        check(Regex("member_authority_test_[0-9a-f]{32}").matches(schema))
        DriverManager.getConnection(url, System.getenv("AUTH_TEST_DB_USER"), System.getenv("AUTH_TEST_DB_PASSWORD")).use { control ->
            control.createStatement().use { statement ->
                statement.executeQuery("SELECT current_database()").use { check(it.next() && it.getString(1) == "refinvest_integration") }
                statement.execute("CREATE SCHEMA $schema")
            }
            try {
                dataSource(schema).use { test(Fixture(it, schema)) }
            } finally {
                control.createStatement().use { it.execute("DROP SCHEMA $schema CASCADE") }
            }
        }
    }

    companion object {
        private const val ISSUER = "https://issuer.invalid/delegation"
        private const val JTI = "test-only-authority-jti"
        private const val CREDENTIAL = "A000000000000000000000000000000000000000000"
        private const val PATH = MemberAuthorityController.PATH
        private val pair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
        private val signingKey by lazy { OwnerQuerySigningKey.prepare("k1", pair.public as RSAPublicKey, pair.private as RSAPrivateKey) }
        private val signer by lazy { NimbusOwnerQueryDelegationSigner(ISSUER) { signingKey } }
        private fun hash(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
        private fun dataSource(schema: String) = HikariDataSource().apply {
            jdbcUrl = System.getenv("AUTH_TEST_JDBC_URL")
            username = System.getenv("AUTH_TEST_DB_USER")
            password = System.getenv("AUTH_TEST_DB_PASSWORD")
            maximumPoolSize = 4
            minimumIdle = 0
            connectionTimeout = 5000
            addDataSourceProperty("currentSchema", schema)
        }
    }
}
