package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpOptions
import com.refinvest.core.tradingreview.adapter.reviewapi.TlsFixture
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.ID
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.TRACE
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.broken
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.bytes
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.error
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.revision
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.get.LedgerRevisionGetGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.sun.net.httpserver.HttpExchange
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LedgerRevisionGetHttpClientTest {
    private lateinit var server: TlsFixture
    private lateinit var client: LedgerRevisionGetHttpClient
    private val handler = AtomicReference<(HttpExchange) -> Unit>()
    private val token = OwnerQueryDelegation("header.claims.signature", Instant.now().plusSeconds(60))

    @BeforeAll fun prepare(@TempDir directory: Path) {
        server = TlsFixture(TlsFixture.identity(directory)) { handler.get()(it) }
        client = LedgerRevisionGetHttpClient(OwnerMetadataHttpOptions(server.origin, { "A".repeat(43) }, Duration.ofSeconds(2),
            Duration.ofSeconds(4), 2, listOf(server.certificate)))
    }

    @AfterAll fun close() {
        if (::client.isInitialized) client.close()
        if (::server.isInitialized) server.close()
    }

    @Test
    fun `one delegated GET relays the original bytes`() {
        val body = bytes(revision())
        val calls = AtomicInteger()
        val problem = AtomicReference<Throwable>()
        handler.set { exchange ->
            runCatching {
                calls.incrementAndGet()
                val headers = exchange.requestHeaders
                assertEquals("GET", exchange.requestMethod)
                assertEquals("/internal/trading-review/v1/ledger-revisions/$ID", exchange.requestURI.toString())
                assertEquals(token.compactToken, headers.getFirst("X-RefInvest-User-Delegation"))
                assertEquals("Bearer " + "A".repeat(43), headers.getFirst("Authorization"))
                assertTrue(headers.getFirst("traceparent").startsWith("00-$TRACE-"))
                assertNull(headers.getFirst("Cookie"))
            }.onFailure(problem::set)
            respond(exchange, 200, body)
        }
        val relay = assertIs<LedgerRevisionRelayResult.Relay>(read(), problem.get()?.toString())
        problem.get()?.let { throw it }
        assertEquals(200, relay.status)
        assertContentEquals(body, relay.body)
        assertEquals(1, calls.get())
    }

    @Test
    fun `a public failure is relayed and an internal or malformed one becomes an upstream failure`() {
        for ((status, code, retryable) in listOf(Triple(400, "REQUEST_INVALID", false), Triple(403, "MEMBER_ACCESS_DENIED", false),
            Triple(404, "RESOURCE_NOT_FOUND", false), Triple(410, "RESOURCE_DELETED", false), Triple(500, "INTERNAL_ERROR", false),
            Triple(503, "AUTHORITY_UNAVAILABLE", true), Triple(503, "TRADING_REVIEW_UNAVAILABLE", true),
            Triple(504, "REQUEST_DEADLINE_EXCEEDED", true))) {
            val body = error(code, retryable)
            handler.set { respond(it, status, body) }
            val relay = assertIs<LedgerRevisionRelayResult.Relay>(read(), code)
            assertEquals(status, relay.status)
            assertContentEquals(body, relay.body)
        }
        for ((status, body) in listOf(401 to error("USER_DELEGATION_INVALID", false), 403 to error("CALLER_NOT_ALLOWED", false),
            404 to error("RESOURCE_DELETED", false), 503 to error("TRADING_REVIEW_UNAVAILABLE", false),
            410 to error("RESOURCE_DELETED", false, "1".repeat(32)), 202 to bytes(revision()), 200 to error("RESOURCE_NOT_FOUND", false))) {
            handler.set { respond(it, status, body) }
            refused("$status")
        }
        handler.set { it.close() }
        refused("lost reply")
    }

    @Test
    fun `only the Revision that was asked for in its contract form is relayed`() {
        fun reply(body: ByteArray) = handler.set { respond(it, 200, body) }
        reply(bytes(revision(8)))
        refused("another Revision")
        for ((name, change) in broken) {
            reply(bytes(revision().apply(change)))
            refused(name)
        }
        reply(bytes(revision()) + "{}".toByteArray())
        refused("a second value")
        reply(bytes(revision()).decodeToString().replaceFirst("{", "{\"id\":\"$ID\",").toByteArray())
        refused("a repeated name")

        // The contract does not require these two, and Go sends a null lineage.
        reply(bytes(revision().apply { remove("dataPolicyVersion"); remove("lineage") }))
        assertIs<LedgerRevisionRelayResult.Relay>(read())
    }

    @Test
    fun `two mebibytes are relayed whole and a larger body is refused`() {
        val body = bytes(revision())
        fun padded(size: Int) = body + ByteArray(size - body.size) { ' '.code.toByte() }
        val largest = padded(LedgerRevisionGetHttpClient.MAX_BYTES)
        handler.set { respond(it, 200, largest) }
        assertContentEquals(largest, assertIs<LedgerRevisionRelayResult.Relay>(read()).body)
        handler.set { respond(it, 200, padded(LedgerRevisionGetHttpClient.MAX_BYTES + 1)) }
        refused("over the limit")
    }

    private fun refused(name: String) = assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR,
        assertIs<LedgerRevisionRelayResult.Failure>(read(), name).kind, name)

    private fun read() = client.get(LedgerRevisionGetGateway.Request(ID, "00-$TRACE-1234567890123456-01", "vendor=value"), token,
        Duration.ofSeconds(8)).result.toCompletableFuture().get(10, TimeUnit.SECONDS)

    private fun respond(exchange: HttpExchange, status: Int, body: ByteArray) {
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.sendResponseHeaders(status, body.size.toLong())
        exchange.responseBody.write(body)
    }
}
