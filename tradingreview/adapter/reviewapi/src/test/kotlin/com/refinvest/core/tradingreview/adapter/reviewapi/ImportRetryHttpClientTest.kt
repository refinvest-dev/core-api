package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.TRACE
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportRetryFixtures.UNKNOWN_MESSAGE
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportRetryFixtures.gone
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.error
import com.refinvest.core.tradingreview.adapter.reviewapi.ImportValidateFixtures.session
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.importsession.retry.ImportRetryGateway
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
class ImportRetryHttpClientTest {
    private lateinit var server: TlsFixture
    private val handler = AtomicReference<(HttpExchange) -> Unit>({ error("No fixture response") })
    private val token = OwnerQueryDelegation("header.claims.signature", Instant.now().plusSeconds(60))
    private val traceParent = "00-$TRACE-1234567890123456-01"

    @BeforeAll fun prepare(@TempDir directory: Path) {
        server = TlsFixture(TlsFixture.identity(directory)) { handler.get()(it) }
    }

    @AfterAll fun close() {
        if (::server.isInitialized) server.close()
    }

    @Test
    fun `TLS sends one POST per call without a body and with the expected headers`() {
        val calls = AtomicInteger()
        handler.set { exchange ->
            calls.incrementAndGet()
            assertEquals("POST", exchange.requestMethod)
            assertEquals("/internal/trading-review/v1/import-sessions/${Long.MAX_VALUE}/retry", exchange.requestURI.toString())
            assertEquals(listOf("Mixed.Key"), exchange.requestHeaders["Idempotency-Key"])
            assertNull(exchange.requestHeaders["Content-type"])
            assertNull(exchange.requestHeaders["Transfer-encoding"])
            assertEquals(listOf("0"), exchange.requestHeaders["Content-length"] ?: listOf("0"))
            assertEquals(token.compactToken, exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            assertTrue(exchange.requestHeaders.getFirst("Authorization").startsWith("Bearer "))
            assertEquals("no-store", exchange.requestHeaders.getFirst("Cache-Control"))
            assertTrue(exchange.requestHeaders.getFirst("traceparent").startsWith("00-$TRACE-"))
            assertNull(exchange.requestHeaders.getFirst("Cookie"))
            assertNull(exchange.requestHeaders.getFirst("Expect"))
            assertEquals(0, exchange.requestBody.readAllBytes().size)
            respond(exchange, 202 to session("VALIDATING", id = Long.MAX_VALUE.toString(), book = "5"))
        }

        client().use { client ->
            repeat(2) {
                val relay = assertIs<ImportSessionRelayResult.Relay>(execute(client, id = Long.MAX_VALUE, key = "Mixed.Key"))
                assertEquals(202, relay.status)
            }
            assertEquals(2, calls.get())
        }
    }

    @Test
    fun `replays in every state and the registered errors pass through byte for byte`() {
        val reply = AtomicReference(202 to session("VALIDATING"))
        val calls = AtomicInteger()
        handler.set { exchange ->
            calls.incrementAndGet()
            exchange.requestBody.readAllBytes()
            respond(exchange, reply.get())
        }
        client().use { client ->
            val relayed = listOf(
                202 to session("VALIDATING"), 202 to session("ACCEPTED"), 202 to session("REJECTED"), 202 to session("PROCESSING_FAILED"),
                202 to session("VALIDATING", rawDeleted = true),
                400 to error("REQUEST_INVALID", false), 403 to error("MEMBER_ACCESS_DENIED", false),
                404 to error("RESOURCE_NOT_FOUND", false), 409 to error("IDEMPOTENCY_PAYLOAD_CONFLICT", false),
                409 to error("CONCURRENT_MODIFICATION", true), 410 to gone("SOURCE_ARTIFACT_EXPIRED"), 410 to gone("RESOURCE_DELETED"),
                422 to error("VERSION_UNAVAILABLE", false), 500 to error("INTERNAL_ERROR", false),
                503 to error("AUTHORITY_UNAVAILABLE", true),
                503 to error("RETRY_IMPORT_SESSION_OUTCOME_UNKNOWN", true, UNKNOWN_MESSAGE),
                504 to error("REQUEST_DEADLINE_EXCEEDED", true),
            )
            for (expected in relayed) {
                reply.set(expected)
                val relay = assertIs<ImportSessionRelayResult.Relay>(execute(client))
                assertEquals(expected.first, relay.status)
                assertContentEquals(expected.second.toByteArray(), relay.body)
            }
            assertEquals(relayed.size, calls.get(), "No automatic second POST")
        }
    }

    @Test
    fun `internal authentication caller failures and contract violations become the upstream error`() {
        val reply = AtomicReference(202 to session("VALIDATING"))
        val calls = AtomicInteger()
        handler.set { exchange ->
            calls.incrementAndGet()
            exchange.requestBody.readAllBytes()
            respond(exchange, reply.get())
        }
        client().use { client ->
            val invalid = listOf(
                401 to error("SERVICE_AUTHENTICATION_FAILED", false), 401 to error("USER_DELEGATION_INVALID", false),
                403 to error("CALLER_NOT_ALLOWED", false),
                202 to session("VALIDATING", id = "22"), 200 to session("VALIDATING"), 201 to session("VALIDATING"),
                409 to error("CONCURRENT_MODIFICATION", false), 410 to error("SOURCE_ARTIFACT_EXPIRED", false), 503 to error("CREATE_IMPORT_SESSION_OUTCOME_UNKNOWN", true),
                503 to error("RETRY_IMPORT_SESSION_OUTCOME_UNKNOWN", true, "다른 메시지"),
                400 to error("REQUEST_INVALID", false, trace = "f".repeat(32)), 429 to error("REQUEST_INVALID", true),
            )
            for (bad in invalid) {
                reply.set(bad)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<ImportSessionRelayResult.Failure>(execute(client)).kind, bad.second)
            }
            assertEquals(invalid.size, calls.get(), "A rejected reply is never retried")
        }
    }

    @Test
    fun `replies without no-store or with encodings are rejected`() {
        val mode = AtomicReference("no-cache")
        handler.set { exchange ->
            exchange.requestBody.readAllBytes()
            val bytes = session("VALIDATING").toByteArray()
            exchange.responseHeaders.set("Content-Type", "application/json")
            when (mode.get()) {
                "no-cache" -> exchange.responseHeaders.set("Cache-Control", "no-cache")
                "missing" -> Unit
                "encoded" -> { exchange.responseHeaders.set("Cache-Control", "no-store"); exchange.responseHeaders.set("Content-Encoding", "gzip") }
                "text" -> { exchange.responseHeaders.set("Cache-Control", "no-store"); exchange.responseHeaders.set("Content-Type", "text/plain") }
            }
            exchange.sendResponseHeaders(202, bytes.size.toLong())
            exchange.responseBody.write(bytes)
        }
        client().use { client ->
            for (kind in listOf("no-cache", "missing", "encoded", "text")) {
                mode.set(kind)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<ImportSessionRelayResult.Failure>(execute(client)).kind, kind)
            }
        }
    }

    @Test
    fun `response loss does not send a second POST`() {
        val calls = AtomicInteger()
        handler.set { exchange ->
            calls.incrementAndGet()
            exchange.requestBody.readAllBytes()
            exchange.close()
        }
        client().use { client ->
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<ImportSessionRelayResult.Failure>(execute(client)).kind)
            assertEquals(1, calls.get())
        }
    }

    @Test
    fun `invalid requests never reach the network`() {
        val calls = AtomicInteger()
        handler.set { calls.incrementAndGet(); respond(it, 202 to session("VALIDATING")) }
        client().use { client ->
            for (request in listOf(request(id = 0), request(id = -1), request(key = ""), request(key = "has space"), request(key = "a".repeat(129)))) {
                val result = client.retry(request, token, Duration.ofSeconds(3)).result.toCompletableFuture().get(5, TimeUnit.SECONDS)
                assertEquals(OwnerMetadataFailure.INVALID_REQUEST, assertIs<ImportSessionRelayResult.Failure>(result).kind)
            }
            assertEquals(0, calls.get())
        }
    }

    @Test
    fun `unusable or expired delegation fails closed without a request`() {
        handler.set { error("must not be reached") }
        client().use { client ->
            val result = client.retry(request(), OwnerQueryDelegation("not a compact token", Instant.now().plusSeconds(60)),
                Duration.ofSeconds(3)).result.toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<ImportSessionRelayResult.Failure>(result).kind)
            val none = client.retry(request(), token, Duration.ZERO).result.toCompletableFuture().get(5, TimeUnit.SECONDS)
            assertEquals(OwnerMetadataFailure.INVALID_REQUEST, assertIs<ImportSessionRelayResult.Failure>(none).kind)
        }
    }

    private fun client() = ImportRetryHttpClient(options())

    private fun options() = OwnerMetadataHttpOptions(server.origin, { "A".repeat(43) },
        Duration.ofSeconds(1), Duration.ofSeconds(2), 2, listOf(server.certificate))

    private fun request(id: Long = 21, key: String = "same.Key") =
        ImportRetryGateway.Request(id, key, traceParent, "vendor=value")

    private fun execute(client: ImportRetryHttpClient, id: Long = 21, key: String = "same.Key") =
        client.retry(request(id, key), token, Duration.ofSeconds(3)).result.toCompletableFuture().get(5, TimeUnit.SECONDS)

    private fun respond(exchange: HttpExchange, reply: Pair<Int, String>) {
        val bytes = reply.second.toByteArray()
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.sendResponseHeaders(reply.first, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }
}
