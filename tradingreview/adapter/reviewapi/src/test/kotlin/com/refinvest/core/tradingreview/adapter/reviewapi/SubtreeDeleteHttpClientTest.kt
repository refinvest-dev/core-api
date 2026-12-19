package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.account.delete.AccountDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.book.delete.BookDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.delete.ImportSessionDeleteGateway
import com.refinvest.core.tradingreview.port.outbound.importsession.deleteartifact.ImportArtifactDeleteGateway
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
class SubtreeDeleteHttpClientTest {
    private lateinit var server: TlsFixture
    private val handler = AtomicReference<(HttpExchange) -> Unit>({ error("No fixture response") })
    private val trace = "12345678901234567890123456789012"
    private val book = Long.MAX_VALUE
    private val request = BookDeleteGateway.Request(book, "same.Key", "00-$trace-1234567890123456-01", "vendor=value")
    private val token = OwnerQueryDelegation("header.claims.signature", Instant.now().plusSeconds(60))
    private val body = """
        { "id":"9223372036854775805","targetType":"TRADING_BOOK","targetId":"$book","requestedScope":"BOOK_SUBTREE",
        "state":"REQUESTED","affectedResources":{"accounts":0,"books":1,"importSessions":1,"artifacts":4,
        "ledgerRevisions":0,"analysisRuns":0,"reprocessingRuns":0,"snapshotStatus":"REQUEST_TIME_SNAPSHOT"},
        "revokedAt":"2026-12-03T03:00:00Z","primaryPurgeStatus":"NOT_STARTED","objectPurgeStatus":"NOT_STARTED",
        "computeRuntimePurgeStatus":"NOT_STARTED","backupPurgeStatus":"IN_PROGRESS","retryable":true,
        "requestedAt":"2026-12-03T03:00:00Z","updatedAt":"2026-12-03T03:00:00Z","startedAt":null,"completedAt":null,"failure":null }
    """.trimIndent()

    @BeforeAll fun prepare(@TempDir directory: Path) {
        server = TlsFixture(TlsFixture.identity(directory)) { handler.get()(it) }
    }

    @AfterAll fun close() {
        if (::server.isInitialized) server.close()
    }

    @Test
    fun `TLS sends bodyless DELETE and preserves admission replay and errors byte for byte`() {
        val reply = AtomicReference(202 to body)
        val calls = AtomicInteger()
        handler.set { exchange ->
            calls.incrementAndGet()
            assertEquals("DELETE", exchange.requestMethod)
            assertEquals("/internal/trading-review/v1/books/$book", exchange.requestURI.toString())
            assertEquals(-1, exchange.requestBody.read())
            assertEquals(listOf("same.Key"), exchange.requestHeaders["Idempotency-Key"])
            assertEquals(token.compactToken, exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            assertTrue(exchange.requestHeaders.getFirst("traceparent").startsWith("00-$trace-"))
            assertNull(exchange.requestHeaders.getFirst("Transfer-Encoding"))
            assertNull(exchange.requestHeaders.getFirst("Baggage"))
            assertNull(exchange.requestHeaders.getFirst("Cookie"))
            respond(exchange, reply.get())
        }

        client().use { client ->
            val completed = body.replace("\"state\":\"REQUESTED\"", "\"state\":\"COMPLETED\"")
                .replace("\"retryable\":true", "\"retryable\":false")
                .replace("\"NOT_STARTED\"", "\"COMPLETED\"")
                .replace("\"completedAt\":null", "\"completedAt\":\"2026-12-03T03:00:01Z\"")
            val failed = body.replace("\"state\":\"REQUESTED\"", "\"state\":\"FAILED\"")
                .replace("\"retryable\":true", "\"retryable\":false")
                .replace("\"failure\":null", """"failure":{"code":"DELETION_PARTIALLY_COMPLETED",
                    "message":"일부 정리가 완료되지 않았습니다.","retryable":false}""")
            val conflict = errorBody("IDEMPOTENCY_PAYLOAD_CONFLICT", "요청을 처리할 수 없습니다.", false)
            val unknown = errorBody("DELETE_BOOK_OUTCOME_UNKNOWN",
                "Book 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 Book으로 다시 시도해 주세요.", true)

            val responses = listOf(202 to body, 202 to completed, 202 to failed, 409 to conflict, 503 to unknown)
            for (response in responses) {
                reply.set(response)
                val relay = assertIs<SubtreeDeleteResult.Relay>(execute(client))
                assertEquals(response.first, relay.status)
                assertContentEquals(response.second.toByteArray(), relay.body)
            }
            assertEquals(responses.size, calls.get())
        }
    }

    @Test
    fun `invalid receipts and internal authority failures stay hidden from the browser`() {
        val reply = AtomicReference(202 to body)
        handler.set { respond(it, reply.get()) }
        client().use { client ->
            for (bad in listOf(
                202 to body.replace("\"targetId\":\"$book\"", "\"targetId\":\"302\""),
                202 to body.replace("\"books\":1", "\"books\":1,\"books\":1"),
                202 to (body + "{}"),
                202 to body.replace("\"books\":1", "\"books\":2"),
                401 to errorBody("USER_DELEGATION_INVALID", "요청을 처리할 수 없습니다.", false),
                403 to errorBody("CALLER_NOT_ALLOWED", "요청을 처리할 수 없습니다.", false),
            )) {
                reply.set(bad)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<SubtreeDeleteResult.Failure>(execute(client)).kind)
            }
            val denied = errorBody("MEMBER_ACCESS_DENIED", "요청을 처리할 수 없습니다.", false)
            reply.set(403 to denied)
            val relay = assertIs<SubtreeDeleteResult.Relay>(execute(client))
            assertEquals(403, relay.status)
            assertContentEquals(denied.toByteArray(), relay.body)
        }
    }

    @Test
    fun `response loss does not send a second DELETE`() {
        val calls = AtomicInteger()
        handler.set { exchange ->
            calls.incrementAndGet()
            assertEquals(-1, exchange.requestBody.read())
            exchange.close()
        }
        client().use { client ->
            assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<SubtreeDeleteResult.Failure>(execute(client)).kind)
            assertEquals(1, calls.get())
        }
    }

    @Test
    fun `Account DELETE uses the Account path and accepts only its own receipt and unknown outcome`() {
        val accountBody = body.replace("TRADING_BOOK", "TRADING_ACCOUNT").replace("BOOK_SUBTREE", "ACCOUNT_SUBTREE")
            .replace(""""accounts":0,"books":1""", """"accounts":1,"books":3""")
        val unknown = errorBody("DELETE_ACCOUNT_OUTCOME_UNKNOWN",
            "Account 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 Account로 다시 시도해 주세요.", true)
        val reply = AtomicReference(202 to accountBody)
        handler.set { exchange ->
            assertEquals("DELETE", exchange.requestMethod)
            assertEquals("/internal/trading-review/v1/accounts/$book", exchange.requestURI.toString())
            assertEquals(-1, exchange.requestBody.read())
            assertEquals(listOf("same.Key"), exchange.requestHeaders["Idempotency-Key"])
            assertEquals(token.compactToken, exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            assertTrue(exchange.requestHeaders.getFirst("traceparent").startsWith("00-$trace-"))
            respond(exchange, reply.get())
        }

        AccountDeleteHttpClient(options()).use { account ->
            val request = AccountDeleteGateway.Request(book, "same.Key", "00-$trace-1234567890123456-01", "vendor=value")
            fun execute() = account.delete(request, token, Duration.ofSeconds(3))
                .result.toCompletableFuture().get(5, TimeUnit.SECONDS)

            val partial = accountBody.replace("REQUEST_TIME_SNAPSHOT", "LEGACY_PARTIAL").replace(""""accounts":1""", """"accounts":0""")
            for (expected in listOf(202 to accountBody, 202 to partial, 503 to unknown)) {
                reply.set(expected)
                val relay = assertIs<SubtreeDeleteResult.Relay>(execute())
                assertEquals(expected.first, relay.status)
                assertContentEquals(expected.second.toByteArray(), relay.body)
            }
            for (invalid in listOf(202 to body, 202 to accountBody.replace(""""accounts":1""", """"accounts":0"""),
                202 to accountBody.replace("," + """"snapshotStatus":"REQUEST_TIME_SNAPSHOT"""", ""),
                503 to unknown.replace("DELETE_ACCOUNT_OUTCOME_UNKNOWN", "DELETE_BOOK_OUTCOME_UNKNOWN"),
                403 to errorBody("CALLER_NOT_ALLOWED", "요청을 처리할 수 없습니다.", false))) {
                reply.set(invalid)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<SubtreeDeleteResult.Failure>(execute()).kind)
            }
        }
    }

    private val artifactBody = """
        { "id":"9223372036854775805","targetType":"TRADING_SOURCE_ARTIFACT","targetId":"$book","requestedScope":"RAW_ONLY",
        "state":"REQUESTED","affectedResources":{"accounts":0,"books":0,"importSessions":0,"artifacts":1,
        "ledgerRevisions":0,"analysisRuns":0,"reprocessingRuns":0,"snapshotStatus":"REQUEST_TIME_SNAPSHOT"},
        "revokedAt":"2026-12-03T03:00:00Z","primaryPurgeStatus":"NOT_APPLICABLE","objectPurgeStatus":"NOT_STARTED",
        "computeRuntimePurgeStatus":"NOT_STARTED","backupPurgeStatus":"NOT_APPLICABLE","retryable":true,
        "requestedAt":"2026-12-03T03:00:00Z","updatedAt":"2026-12-03T03:00:00Z","startedAt":null,"completedAt":null,"failure":null }
    """.trimIndent()

    @Test
    fun `Raw-only DELETE uses the source artifact path and its own receipt and errors`() {
        val calls = AtomicInteger()
        val reply = AtomicReference(202 to artifactBody)
        handler.set { exchange ->
            calls.incrementAndGet()
            assertEquals("DELETE", exchange.requestMethod)
            assertEquals("/internal/trading-review/v1/source-artifacts/$book", exchange.requestURI.toString())
            assertEquals(-1, exchange.requestBody.read())
            assertEquals(listOf("Same.Key"), exchange.requestHeaders["Idempotency-Key"])
            assertEquals(token.compactToken, exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            assertTrue(exchange.requestHeaders.getFirst("traceparent").startsWith("00-$trace-"))
            respond(exchange, reply.get())
        }

        ImportArtifactDeleteHttpClient(options()).use { artifact ->
            val request = ImportArtifactDeleteGateway.Request(book, "Same.Key", "00-$trace-1234567890123456-01", "vendor=value")
            fun execute() = artifact.delete(request, token, Duration.ofSeconds(3))
                .result.toCompletableFuture().get(5, TimeUnit.SECONDS)

            val completed = artifactBody.replace("\"state\":\"REQUESTED\"", "\"state\":\"COMPLETED\"")
                .replace("\"retryable\":true", "\"retryable\":false").replace("\"NOT_STARTED\"", "\"COMPLETED\"")
                .replace("\"completedAt\":null", "\"completedAt\":\"2026-12-03T03:00:01Z\"")
            val legacy = artifactBody.replace("REQUEST_TIME_SNAPSHOT", "LEGACY_PARTIAL").replace("\"artifacts\":1", "\"artifacts\":0")
            val missing = artifactBody.replace(",\"snapshotStatus\":\"REQUEST_TIME_SNAPSHOT\"", "").replace("\"artifacts\":1", "\"artifacts\":4")
            val unknown = errorBody("DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN",
                "원본 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 원본으로 다시 시도해 주세요.", true)
            val relayed = listOf(
                202 to artifactBody, 202 to completed, 202 to legacy, 202 to missing,
                409 to errorBody("IDEMPOTENCY_PAYLOAD_CONFLICT", "요청을 처리할 수 없습니다.", false),
                409 to errorBody("CONCURRENT_MODIFICATION", "요청을 처리할 수 없습니다.", true),
                403 to errorBody("MEMBER_ACCESS_DENIED", "요청을 처리할 수 없습니다.", false),
                404 to errorBody("RESOURCE_NOT_FOUND", "요청을 처리할 수 없습니다.", false),
                410 to errorBody("RESOURCE_DELETED", "요청을 처리할 수 없습니다.", false),
                503 to unknown, 504 to errorBody("REQUEST_DEADLINE_EXCEEDED", "요청을 처리할 수 없습니다.", true),
            )
            for (expected in relayed) {
                reply.set(expected)
                val relay = assertIs<SubtreeDeleteResult.Relay>(execute())
                assertEquals(expected.first, relay.status)
                assertContentEquals(expected.second.toByteArray(), relay.body)
            }
            assertEquals(relayed.size, calls.get())

            val invalid = listOf(
                202 to body, // Book receipt
                202 to artifactBody.replace("TRADING_SOURCE_ARTIFACT", "TRADING_ACCOUNT"),
                202 to artifactBody.replace("\"artifacts\":1", "\"artifacts\":2"),
                202 to artifactBody.replace("\"books\":0", "\"books\":1"),
                202 to artifactBody.replace("\"primaryPurgeStatus\":\"NOT_APPLICABLE\"", "\"primaryPurgeStatus\":\"NOT_STARTED\""),
                202 to artifactBody.replace("\"backupPurgeStatus\":\"NOT_APPLICABLE\"", "\"backupPurgeStatus\":\"IN_PROGRESS\""),
                202 to artifactBody.replace("\"failure\":null", "\"failure\":null,\"backupPurgeDueAt\":\"2026-12-03T03:00:00Z\""),
                202 to artifactBody.replace("\"targetId\":\"$book\"", "\"targetId\":\"302\""),
                // Another subtree's outcome code or retryable flag is not part of this contract.
                503 to unknown.replace("DELETE_SOURCE_ARTIFACT_OUTCOME_UNKNOWN", "DELETE_ACCOUNT_OUTCOME_UNKNOWN"),
                409 to errorBody("CONCURRENT_MODIFICATION", "요청을 처리할 수 없습니다.", false),
                409 to errorBody("IDEMPOTENCY_PAYLOAD_CONFLICT", "요청을 처리할 수 없습니다.", true),
                // Internal service authentication, delegation and caller failures never reach the browser.
                401 to errorBody("SERVICE_AUTHENTICATION_FAILED", "요청을 처리할 수 없습니다.", false),
                401 to errorBody("USER_DELEGATION_INVALID", "요청을 처리할 수 없습니다.", false),
                403 to errorBody("CALLER_NOT_ALLOWED", "요청을 처리할 수 없습니다.", false),
            )
            for (bad in invalid) {
                reply.set(bad)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<SubtreeDeleteResult.Failure>(execute()).kind, bad.second)
            }
            assertEquals(relayed.size + invalid.size, calls.get(), "No automatic second DELETE")
        }
    }

    private val sessionBody = """
        { "id":"9223372036854775805","targetType":"TRADING_IMPORT_SESSION","targetId":"$book","requestedScope":"IMPORT_SESSION_SUBTREE",
        "state":"REQUESTED","affectedResources":{"accounts":0,"books":0,"importSessions":1,"artifacts":2,
        "ledgerRevisions":3,"analysisRuns":0,"reprocessingRuns":0,"snapshotStatus":"REQUEST_TIME_SNAPSHOT"},
        "revokedAt":"2026-12-03T03:00:00Z","primaryPurgeStatus":"NOT_STARTED","objectPurgeStatus":"NOT_STARTED",
        "computeRuntimePurgeStatus":"NOT_STARTED","backupPurgeStatus":"IN_PROGRESS","backupPurgeDueAt":"2027-01-02T03:00:00Z",
        "retryable":true,"requestedAt":"2026-12-03T03:00:00Z","updatedAt":"2026-12-03T03:00:00Z","startedAt":null,"completedAt":null,"failure":null }
    """.trimIndent()

    @Test
    fun `ImportSession DELETE keeps the stored scope spelling and its own receipt and errors`() {
        val calls = AtomicInteger()
        val reply = AtomicReference(202 to sessionBody)
        handler.set { exchange ->
            calls.incrementAndGet()
            assertEquals("DELETE", exchange.requestMethod)
            assertEquals("/internal/trading-review/v1/import-sessions/$book", exchange.requestURI.toString())
            assertEquals(-1, exchange.requestBody.read())
            assertEquals(listOf("Same.Key"), exchange.requestHeaders["Idempotency-Key"])
            assertEquals(token.compactToken, exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            assertTrue(exchange.requestHeaders.getFirst("traceparent").startsWith("00-$trace-"))
            respond(exchange, reply.get())
        }

        ImportSessionDeleteHttpClient(options()).use { session ->
            val request = ImportSessionDeleteGateway.Request(book, "Same.Key", "00-$trace-1234567890123456-01", "vendor=value")
            fun execute() = session.delete(request, token, Duration.ofSeconds(3))
                .result.toCompletableFuture().get(5, TimeUnit.SECONDS)

            // A preserved legacy request keeps its spelling and its partial counts.
            val legacy = sessionBody.replace("IMPORT_SESSION_SUBTREE", "IMPORT_SUBTREE")
                .replace("REQUEST_TIME_SNAPSHOT", "LEGACY_PARTIAL").replace("\"importSessions\":1", "\"importSessions\":0")
            val unknown = errorBody("DELETE_IMPORT_SESSION_OUTCOME_UNKNOWN",
                "가져오기 삭제 접수 결과를 확인할 수 없습니다. 같은 키와 가져오기로 다시 시도해 주세요.", true)
            val relayed = listOf(
                202 to sessionBody, 202 to legacy,
                409 to errorBody("IDEMPOTENCY_PAYLOAD_CONFLICT", "요청을 처리할 수 없습니다.", false),
                409 to errorBody("CONCURRENT_MODIFICATION", "요청을 처리할 수 없습니다.", true),
                410 to errorBody("RESOURCE_DELETED", "요청을 처리할 수 없습니다.", false),
                503 to unknown,
            )
            for (expected in relayed) {
                reply.set(expected)
                val relay = assertIs<SubtreeDeleteResult.Relay>(execute())
                assertEquals(expected.first, relay.status)
                assertContentEquals(expected.second.toByteArray(), relay.body)
            }

            val invalid = listOf(
                202 to artifactBody,
                202 to sessionBody.replace("IMPORT_SESSION_SUBTREE", "BOOK_SUBTREE"),
                202 to sessionBody.replace("\"artifacts\":2", "\"artifacts\":3"),
                202 to sessionBody.replace("\"importSessions\":1", "\"importSessions\":2"),
                202 to sessionBody.replace("\"books\":0", "\"books\":1"),
                202 to sessionBody.replace("\"targetId\":\"$book\"", "\"targetId\":\"302\""),
                503 to unknown.replace("DELETE_IMPORT_SESSION_OUTCOME_UNKNOWN", "DELETE_BOOK_OUTCOME_UNKNOWN"),
                409 to errorBody("CONCURRENT_MODIFICATION", "요청을 처리할 수 없습니다.", false),
                403 to errorBody("CALLER_NOT_ALLOWED", "요청을 처리할 수 없습니다.", false),
            )
            for (bad in invalid) {
                reply.set(bad)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, assertIs<SubtreeDeleteResult.Failure>(execute()).kind, bad.second)
            }
            assertEquals(relayed.size + invalid.size, calls.get(), "No automatic second DELETE")
        }
    }

    @Test
    fun `Book and Account clients keep refusing the Raw-only concurrent modification code`() {
        handler.set { respond(it, 409 to errorBody("CONCURRENT_MODIFICATION", "요청을 처리할 수 없습니다.", true)) }
        client().use { assertIs<SubtreeDeleteResult.Failure>(execute(it)) }
        AccountDeleteHttpClient(options()).use { account ->
            val request = AccountDeleteGateway.Request(book, "same.Key", "00-$trace-1234567890123456-01", null)
            assertIs<SubtreeDeleteResult.Failure>(account.delete(request, token, Duration.ofSeconds(3))
                .result.toCompletableFuture().get(5, TimeUnit.SECONDS))
        }
    }

    private fun client() = BookDeleteHttpClient(options())

    private fun options() = OwnerMetadataHttpOptions(server.origin, { "A".repeat(43) },
        Duration.ofSeconds(1), Duration.ofSeconds(2), 2, listOf(server.certificate))

    private fun execute(client: BookDeleteHttpClient): SubtreeDeleteResult =
        client.delete(request, token, Duration.ofSeconds(3)).result.toCompletableFuture().get(5, TimeUnit.SECONDS)

    private fun respond(exchange: HttpExchange, reply: Pair<Int, String>) {
        val bytes = reply.second.toByteArray()
        exchange.responseHeaders.set("Content-Type", "application/json")
        exchange.responseHeaders.set("Cache-Control", "no-store")
        exchange.sendResponseHeaders(reply.first, bytes.size.toLong())
        exchange.responseBody.write(bytes)
    }

    private fun errorBody(code: String, message: String, retryable: Boolean) =
        """{ "traceId":"$trace","code":"$code","message":"$message","retryable":$retryable }"""
}
