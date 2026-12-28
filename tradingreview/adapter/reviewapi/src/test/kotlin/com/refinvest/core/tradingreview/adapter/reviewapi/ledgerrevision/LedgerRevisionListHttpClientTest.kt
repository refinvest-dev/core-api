package com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision

import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpOptions
import com.refinvest.core.tradingreview.adapter.reviewapi.TlsFixture
import com.refinvest.core.tradingreview.adapter.reviewapi.createRelaySpool
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.BOOK
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.TRACE
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.bytes
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.error
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.page
import com.refinvest.core.tradingreview.adapter.reviewapi.ledgerrevision.LedgerRevisionFixtures.revision
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelaySink
import com.refinvest.core.tradingreview.port.outbound.ledgerrevision.list.LedgerRevisionListGateway
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

// The staged transport itself is tested with the ImportSession list. This is what the ledger list adds to it.
class LedgerRevisionListHttpClientTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `a checked page is sent whole and anything else sends no byte`() {
        val reply = AtomicReference<Pair<Int, ByteArray>>()
        val target = AtomicReference<String>()
        val good = bytes(page(listOf(revision(9), revision(8)), page = 2, size = 5, total = 12))
        TlsFixture(TlsFixture.identity(directory)) { exchange ->
            target.set(exchange.requestURI.toString())
            val (status, body) = reply.get()
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.sendResponseHeaders(status, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }.use { upstream ->
            val spool = createRelaySpool(directory)
            LedgerRevisionListHttpClient(OwnerMetadataHttpOptions(upstream.origin, { "A".repeat(43) }, Duration.ofSeconds(5),
                Duration.ofSeconds(5), 2, listOf(upstream.certificate)), spool, totalStagingBytes = 1L shl 20, pageBytes = 64 shl 10).use { client ->
                fun send(sink: Capture) = client.list(LedgerRevisionListGateway.Request(BOOK, 2, 5, "00-$TRACE-1234567890123456-01", null),
                    OwnerQueryDelegation("header.claims.signature", Instant.now().plusSeconds(60)), Duration.ofSeconds(12)).send(sink)

                val denied = error("RESOURCE_DELETED", false)
                for ((status, body) in listOf(200 to good, 410 to denied)) {
                    reply.set(status to body)
                    val sink = Capture()
                    assertNull(send(sink))
                    assertEquals(status to body.size.toLong(), sink.response)
                    assertContentEquals(body, sink.body.toByteArray())
                }
                assertEquals("/internal/trading-review/v1/books/201/ledger-revisions?page=2&size=5", target.get())

                for (refused in listOf(
                    200 to bytes(page(listOf(revision(9)), page = 2, size = 5, total = 12)),
                    200 to bytes(page(listOf(revision(8), revision(9)), page = 2, size = 5, total = 12)),
                    200 to good + ByteArray(64 shl 10) { ' '.code.toByte() },
                    401 to error("USER_DELEGATION_INVALID", false),
                    403 to error("CALLER_NOT_ALLOWED", false),
                )) {
                    reply.set(refused)
                    val sink = Capture()
                    assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, send(sink))
                    assertNull(sink.response)
                    assertEquals(1, Files.list(spool).use { it.count() }, "only the lock file stays")
                }
            }
        }
    }

    private class Capture : StagedRelaySink {
        val body = ByteArrayOutputStream()
        var response: Pair<Int, Long>? = null
            private set

        override fun begin(status: Int, length: Long): OutputStream {
            response = status to length
            return body
        }

        override fun abort() = Unit
    }
}
