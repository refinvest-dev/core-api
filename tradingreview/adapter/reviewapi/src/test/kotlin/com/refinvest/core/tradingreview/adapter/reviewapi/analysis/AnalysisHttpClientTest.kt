package com.refinvest.core.tradingreview.adapter.reviewapi.analysis

import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpOptions
import com.refinvest.core.tradingreview.adapter.reviewapi.TlsFixture
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.ENTRY
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.EXPOSURE
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.TRACE
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.admit
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.bytes
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.error
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.sample
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.successes
import com.refinvest.core.tradingreview.adapter.reviewapi.analysis.AnalysisFixtures.unitId
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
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
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AnalysisHttpClientTest {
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
    fun `each operation sends its own internal request once and relays the reply`() {
        val base = "/internal/trading-review/v1"
        val targets = mapOf(
            AnalysisOperation.ADMIT to "$base/ledger-revisions/51/analyses",
            AnalysisOperation.RUN_READ to "$base/analysis-runs/71",
            AnalysisOperation.RUNS_LIST to "$base/books/31/analysis-runs?page=0&size=20",
            AnalysisOperation.REVIEW_READ to "$base/analysis-runs/71/review",
            AnalysisOperation.METRIC_READ to "$base/analysis-runs/71/metrics/$ENTRY",
            AnalysisOperation.METRIC_PAIRS_LIST to "$base/analysis-runs/71/metrics/$EXPOSURE/pairs?page=1&size=1",
            AnalysisOperation.REVIEW_UNITS_LIST to "$base/analysis-runs/71/review-units?page=0&size=20&metricId=$ENTRY&membershipRole=SUBJECT",
            AnalysisOperation.REVIEW_UNIT_READ to "$base/analysis-runs/71/review-units/$unitId",
            AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ to "$base/analysis-runs/71/review-units/$unitId/evidence?page=0&size=2",
        )
        for ((request, node) in successes.distinctBy { it.first.operation }) {
            val calls = AtomicInteger()
            val problems = AtomicReference<Throwable>()
            val post = request.operation == AnalysisOperation.ADMIT
            handler.set { exchange ->
                runCatching {
                    calls.incrementAndGet()
                    val headers = exchange.requestHeaders
                    assertEquals(if (post) "POST" else "GET", exchange.requestMethod)
                    assertEquals(targets[request.operation], exchange.requestURI.toString())
                    assertEquals(token.compactToken, headers.getFirst("X-RefInvest-User-Delegation"))
                    assertEquals("Bearer " + "A".repeat(43), headers.getFirst("Authorization"))
                    assertTrue(headers.getFirst("traceparent").startsWith("00-$TRACE-"))
                    assertNull(headers.getFirst("Cookie"))
                    assertEquals(if (post) listOf(admit.idempotencyKey) else null, headers["Idempotency-Key"])
                    assertEquals(if (post) listOf("application/json") else null, headers["Content-type"])
                    assertContentEquals(if (post) admit.body else ByteArray(0), exchange.requestBody.readAllBytes())
                }.onFailure(problems::set)
                respond(exchange, (if (post) 202 else 200) to bytes(node))
            }
            client(request.operation).use { client ->
                val relay = assertIs<AnalysisRelayResult.Relay>(relay(client, request), "${request.operation} ${problems.get()}")
                problems.get()?.let { throw it }
                assertContentEquals(bytes(node), relay.body)
                assertEquals(1, calls.get())
            }
        }
    }

    @Test
    fun `filters are sent only when given and a unit ID keeps its characters`() {
        val seen = AtomicReference<String>()
        handler.set { exchange ->
            seen.set(exchange.requestURI.toString())
            respond(exchange, 404 to error("RESOURCE_NOT_FOUND", false).toByteArray())
        }
        client(AnalysisOperation.REVIEW_UNITS_LIST).use { client ->
            relay(client, AnalysisRequest.ReviewUnitsList("71", 2, 5, null, "EXCLUDED"))
            assertTrue(seen.get().endsWith("/review-units?page=2&size=5&membershipRole=EXCLUDED"), seen.get())
            relay(client, AnalysisRequest.ReviewUnitsList("71", 2, 5, null, null))
            assertTrue(seen.get().endsWith("/review-units?page=2&size=5"), seen.get())
        }
        val ids = listOf("a b" to "a%20b", "a+b" to "a%2Bb", "a/b?c#d" to "a%2Fb%3Fc%23d", "단위" to "%EB%8B%A8%EC%9C%84", "100%" to "100%25")
        client(AnalysisOperation.REVIEW_UNIT_READ).use { client ->
            for ((id, escaped) in ids) {
                relay(client, AnalysisRequest.ReviewUnitRead("71", id))
                assertTrue(seen.get().endsWith("/review-units/$escaped"), seen.get())
            }
        }
        client(AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ).use { client ->
            for ((id, escaped) in ids) {
                relay(client, AnalysisRequest.ReviewUnitEvidenceRead("71", id, 3, 100))
                assertTrue(seen.get().endsWith("/review-units/$escaped/evidence?page=3&size=100"), seen.get())
            }
        }
    }

    @Test
    fun `a request Go would refuse for its length or another operation is not sent`() {
        handler.set { error("must not be reached") }
        client(AnalysisOperation.RUN_READ).use { client ->
            val prefix = "/internal/trading-review/v1/analysis-runs/".length
            for (request in listOf(AnalysisRequest.RunRead("7".repeat(257 - prefix)), AnalysisRequest.ReviewRead("71"))) {
                assertEquals(OwnerMetadataFailure.INVALID_REQUEST, assertIs<AnalysisRelayResult.Failure>(relay(client, request)).kind)
            }
            handler.set { respond(it, 404 to error("RESOURCE_NOT_FOUND", false).toByteArray()) }
            assertIs<AnalysisRelayResult.Relay>(relay(client, AnalysisRequest.RunRead("7".repeat(256 - prefix))))
        }
    }

    @Test
    fun `a lost or refused reply is one upstream failure without a second request`() {
        val calls = AtomicInteger()
        val reply = AtomicReference<Pair<Int, ByteArray>?>(null)
        handler.set { exchange ->
            calls.incrementAndGet()
            exchange.requestBody.readAllBytes()
            reply.get()?.let { respond(exchange, it) } ?: exchange.close()
        }
        client(AnalysisOperation.ADMIT).use { client ->
            val replies = listOf(null, 401 to error("USER_DELEGATION_INVALID", false).toByteArray(), 200 to bytes(sample("runPending")),
                202 to bytes(sample("runPending").put("ledgerRevisionId", "52")))
            for (next in replies) {
                reply.set(next)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<AnalysisRelayResult.Failure>(relay(client, admit)).kind)
            }
            assertEquals(replies.size, calls.get())
        }
    }

    @Test
    fun `a result of two mebibytes is relayed whole and a larger one is refused`() {
        val body = bytes(sample("review"))
        fun padded(size: Int) = body + ByteArray(size - body.size) { ' '.code.toByte() }
        client(AnalysisOperation.REVIEW_READ).use { client ->
            val request = AnalysisRequest.ReviewRead("71")
            val largest = padded(2 * 1024 * 1024)
            handler.set { respond(it, 200 to largest) }
            assertContentEquals(largest, assertIs<AnalysisRelayResult.Relay>(relay(client, request)).body)
            handler.set { respond(it, 200 to padded(2 * 1024 * 1024 + 1)) }
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<AnalysisRelayResult.Failure>(relay(client, request)).kind)
        }
    }

    @Test
    fun `admission refuses to run with transport retries of writes`() {
        val name = "jdk.httpclient.enableAllMethodRetry"
        val previous = System.getProperty(name)
        try {
            for (value in listOf("", "true", "TRUE")) {
                System.setProperty(name, value)
                assertFailsWith<IllegalArgumentException> { client(AnalysisOperation.ADMIT) }
                client(AnalysisOperation.RUN_READ).close()
            }
        } finally {
            if (previous == null) System.clearProperty(name) else System.setProperty(name, previous)
        }
    }

    private fun client(operation: AnalysisOperation) = AnalysisHttpClient(OwnerMetadataHttpOptions(server.origin, { "A".repeat(43) },
        Duration.ofSeconds(2), Duration.ofSeconds(4), 2, listOf(server.certificate)), operation)

    private fun relay(client: AnalysisHttpClient, request: AnalysisRequest) =
        client.relay(request, traceParent, "vendor=value", token, Duration.ofSeconds(8)).result.toCompletableFuture().get(10, TimeUnit.SECONDS)

    private fun respond(exchange: HttpExchange, reply: Pair<Int, ByteArray>) {
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.sendResponseHeaders(reply.first, reply.second.size.toLong())
        exchange.responseBody.write(reply.second)
    }
}
