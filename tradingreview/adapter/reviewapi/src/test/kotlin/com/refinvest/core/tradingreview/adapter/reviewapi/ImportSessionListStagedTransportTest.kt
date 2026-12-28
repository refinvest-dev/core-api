package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelaySink
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.sun.net.httpserver.HttpExchange
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.AclEntry
import java.nio.file.attribute.AclEntryFlag.FILE_INHERIT
import java.nio.file.attribute.AclEntryPermission
import java.nio.file.attribute.AclEntryType.ALLOW
import java.nio.file.attribute.AclFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.util.EnumSet
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicReference
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ImportSessionListStagedTransportTest {
    @TempDir
    lateinit var directory: Path

    private val page = requireNotNull(javaClass.getResourceAsStream("/import-session-list-sizing.json"))
        .use { it.readAllBytes() }

    @Test
    fun `sends the exact validated page over a fixed delegated TLS request`() {
        data class Request(val method: String, val path: String, val authorization: String, val delegation: String, val trace: String)

        val file = System.getenv("TRADING_REVIEW_IMPORT_LIST_TRANSPORT_SAMPLE")?.let(Path::of)
        val request = if (file == null) query else query.copy(size = 100)
        val length = file?.let(Files::size) ?: page.size.toLong()
        val expected = MessageDigest.getInstance("SHA-256")
        if (file == null) {
            expected.update(page)
        } else {
            Files.newInputStream(file).use { it.transferTo(DigestOutputStream(OutputStream.nullOutputStream(), expected)) }
        }

        val seen = AtomicReference<Request>()
        fixture { upstream ->
            seen.set(Request(
                upstream.requestMethod, upstream.requestURI.toString(),
                upstream.requestHeaders.getFirst("Authorization"),
                upstream.requestHeaders.getFirst("X-RefInvest-User-Delegation"),
                upstream.requestHeaders.getFirst("traceparent"),
            ))
            upstream.headers(200, length)
            upstream.responseBody.use { if (file == null) it.write(page) else Files.copy(file, it) }
        }.use { upstream ->
            val spool = spool()
            val budget = ImportSessionListReadBudget(pageBytes = length.toInt())
            transport(upstream, spool, budget).use { transport ->
                val digest = MessageDigest.getInstance("SHA-256")
                val sink = Capture(DigestOutputStream(OutputStream.nullOutputStream(), digest))

                assertNull(call(transport, Duration.ofSeconds(60), request, budget).send(sink))
                assertEquals(200 to length, sink.response)
                assertArrayEquals(expected.digest(), digest.digest())
                val outbound = seen.get()
                assertEquals("GET", outbound.method)
                assertEquals("/internal/trading-review/v1/books/$book/imports?page=0&size=${request.size}", outbound.path)
                assertEquals("Bearer $credential", outbound.authorization)
                assertEquals(delegation.compactToken, outbound.delegation)
                assertEquals(traceId, outbound.trace.split('-')[1])
                assertEquals("01", outbound.trace.split('-')[3])
                assertClean(spool)
            }
        }
    }

    @Test
    fun `preserves a public error and rejects misleading status framing trace or DTO before opening the sink`() {
        val selected = AtomicReference<Response>()
        fixture { upstream ->
            val response = selected.get()
            upstream.headers(response.status, response.length, response.mediaType)
            upstream.responseBody.use { it.write(response.body) }
        }.use { upstream ->
            val spool = spool()
            val budget = ImportSessionListReadBudget(pageBytes = 32 shl 10)
            transport(upstream, spool, budget).use { transport ->
                val deleted = errorBody("RESOURCE_DELETED", traceId)
                selected.set(Response(410, deleted))
                val buffer = ByteArrayOutputStream()
                val sink = Capture(buffer)

                assertNull(call(transport).send(sink))
                assertEquals(410 to deleted.size.toLong(), sink.response)
                assertArrayEquals(deleted, buffer.toByteArray())

                val tooLong = page + ByteArray(budget.pageBytes - page.size + 1) { ' '.code.toByte() }
                val rejected = listOf(
                    Response(401, errorBody("CALLER_AUTHENTICATION_REQUIRED", traceId)),
                    Response(403, errorBody("CALLER_ACCESS_DENIED", traceId)),
                    Response(410, errorBody("RESOURCE_DELETED", "1".repeat(32))),
                    Response(410, errorBody("RESOURCE_DELETED", traceId) + ByteArray(17 shl 10), length = 0),
                    Response(200, page, mediaType = "text/plain"),
                    Response(200, page.decodeToString().replace(book, "7").encodeToByteArray()),
                    Response(200, page + "{}".encodeToByteArray()),
                    Response(200, tooLong),
                    Response(200, tooLong, length = 0),
                )

                for (response in rejected) {
                    selected.set(response)
                    val unopened = Capture()
                    assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, call(transport).send(unopened))
                    assertNull(unopened.response)
                    assertClean(spool)
                }
            }
        }
    }

    @Test
    fun `rejects a received page when decoding exhausts its own token budget`() {
        fixture { it.writePage() }.use { upstream ->
            val spool = spool()
            val budget = ImportSessionListReadBudget(pageBytes = page.size, sessionTokens = 1)
            transport(upstream, spool, budget).use { transport ->
                val sink = Capture()
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, call(transport, budget = budget).send(sink))
                assertNull(sink.response)
                assertClean(spool)
            }
        }
    }

    @Test
    fun `staging quota stays reserved through downstream close`() {
        fixture { it.writePage() }.use { upstream ->
            val spool = spool()
            transport(upstream, spool).use { transport ->
                Executors.newVirtualThreadPerTaskExecutor().use { worker ->
                    val entered = CountDownLatch(1)
                    val release = CountDownLatch(1)
                    val output = object : OutputStream() {
                        override fun write(value: Int) = Unit
                        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
                        override fun close() {
                            entered.countDown()
                            check(release.await(10, SECONDS))
                        }
                    }

                    val first = worker.submit<OwnerMetadataFailure?> { call(transport).send(Capture(output)) }
                    try {
                        check(entered.await(10, SECONDS))
                        val refused = Capture()
                        assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, call(transport).send(refused))
                        assertNull(refused.response)
                    } finally {
                        release.countDown()
                    }

                    assertNull(first.get(10, SECONDS))
                    assertClean(spool)
                    assertNull(call(transport).send(Capture()))
                }
            }
        }
    }

    @Test
    fun `downstream cancellation and deadline abort a blocked send and release the cleaned slot`() {
        fixture { it.writePage() }.use { upstream ->
            val spool = spool()
            transport(upstream, spool).use { transport ->
                Executors.newVirtualThreadPerTaskExecutor().use { worker ->
                    for (cancel in listOf(true, false)) {
                        val entered = CountDownLatch(1)
                        val aborted = CountDownLatch(1)
                        val output = object : OutputStream() {
                            override fun write(value: Int) {
                                entered.countDown()
                                check(aborted.await(10, SECONDS))
                                throw IOException("Test downstream aborted")
                            }

                            override fun write(bytes: ByteArray, offset: Int, length: Int) = write(0)
                        }
                        val first = call(transport, Duration.ofSeconds(if (cancel) 12 else 3))
                        val streaming = worker.submit<OwnerMetadataFailure?> {
                            first.send(Capture(output, onAbort = aborted::countDown))
                        }

                        check(entered.await(10, SECONDS))
                        assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, call(transport).send(Capture()))
                        if (cancel) first.cancel()

                        val failure = assertThrows(ExecutionException::class.java) { streaming.get(8, SECONDS) }
                        assertEquals(IOException::class.java, failure.cause?.javaClass)
                        assertClean(spool)
                        assertNull(call(transport).send(Capture()))
                    }
                }
            }
        }
    }

    @Test
    fun `stalled upstream body unwinds on cancel deadline and transport close without EOF`() {
        val current = AtomicReference<Stall>()
        fixture { upstream ->
            val stall = current.get()
            upstream.headers(200, page.size.toLong())
            upstream.responseBody.write(page, 0, 1)
            upstream.responseBody.flush()
            stall.entered.countDown()
            check(stall.release.await(15, SECONDS))
        }.use { upstream ->
            val spool = spool()
            transport(upstream, spool).use { transport ->
                Executors.newVirtualThreadPerTaskExecutor().use { worker ->
                    for (action in listOf("cancel", "deadline", "close")) {
                        val stall = Stall()
                        val sink = Capture()
                        current.set(stall)
                        val call = call(transport, Duration.ofSeconds(if (action == "deadline") 3 else 12))
                        val running = worker.submit<OwnerMetadataFailure?> { call.send(sink) }
                        try {
                            check(stall.entered.await(10, SECONDS))
                            when (action) {
                                "cancel" -> {
                                    call.cancel()
                                    val failure = assertThrows(ExecutionException::class.java) { running.get(8, SECONDS) }
                                    assertEquals(CancellationException::class.java, failure.cause?.javaClass)
                                }
                                "deadline" -> assertEquals(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED, running.get(8, SECONDS))
                                "close" -> {
                                    transport.close()
                                    assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, running.get(8, SECONDS))
                                }
                            }
                            assertNull(sink.response)
                            assertClean(spool)
                        } finally {
                            stall.release.countDown()
                        }
                    }
                    assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, call(transport).send(Capture()))
                }
            }
        }
    }

    @Test
    fun `spool ownership rejects a second transport and preserves unexpected files`() {
        val spool = spool()
        RelaySpool(spool).use {
            assertThrows(OverlappingFileLockException::class.java) { RelaySpool(spool).close() }
        }
        val pending = spool.resolve("pending.tmp")
        Files.writeString(pending, "unexpected")

        assertThrows(IllegalArgumentException::class.java) { RelaySpool(spool).close() }
        assertEquals("unexpected", Files.readString(pending))
    }

    @Test
    fun `the last send releases the spool after shutdown budget runs out`() {
        fixture { it.writePage() }.use { upstream ->
            val spool = spool()
            transport(upstream, spool).use { transport ->
                Executors.newVirtualThreadPerTaskExecutor().use { worker ->
                    val closing = CountDownLatch(1)
                    val release = CountDownLatch(1)
                    val output = object : OutputStream() {
                        override fun write(value: Int) = Unit
                        override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
                        override fun close() {
                            closing.countDown()
                            check(release.await(10, SECONDS))
                        }
                    }
                    val running = worker.submit<OwnerMetadataFailure?> { call(transport).send(Capture(output)) }
                    try {
                        check(closing.await(10, SECONDS))
                        assertThrows(IllegalStateException::class.java) { transport.close(Duration.ZERO) }
                        assertThrows(OverlappingFileLockException::class.java) { RelaySpool(spool).close() }
                    } finally {
                        release.countDown()
                    }
                    val failure = assertThrows(ExecutionException::class.java) { running.get(10, SECONDS) }
                    assertEquals(IOException::class.java, failure.cause?.javaClass)
                    RelaySpool(spool).close()
                    assertClean(spool)
                }
            }
        }
    }

    private fun transport(
        upstream: TlsFixture, spool: Path, budget: ImportSessionListReadBudget = ImportSessionListReadBudget(pageBytes = page.size),
    ) = StagedRelayTransport(
        OwnerMetadataHttpOptions(
            origin = upstream.origin, credential = { credential }, rootCertificates = listOf(upstream.certificate),
            connectTimeout = Duration.ofSeconds(5), shutdownTimeout = Duration.ofSeconds(5), maxInFlight = 2,
        ),
        spool, totalStagingBytes = budget.pageBytes.toLong(), budget.pageBytes,
    )

    private fun fixture(handler: (HttpExchange) -> Unit) = TlsFixture(TlsFixture.identity(directory), handler)

    private fun call(
        transport: StagedRelayTransport, timeout: Duration = Duration.ofSeconds(12),
        request: ImportSessionListPageDecoder.Request = query, budget: ImportSessionListReadBudget = ImportSessionListReadBudget(),
    ) = transport.call(
        "/internal/trading-review/v1/books/${request.book}/imports?page=${request.page}&size=${request.size}",
        delegation, timeout, traceParent, null,
    ) { source, cancelled -> ImportSessionListPageDecoder(budget).validate(source, request, cancelled) }

    private fun spool(): Path {
        val path = directory.resolve("spool")
        if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
            return Files.createDirectory(path, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
        }
        Files.createDirectory(path)
        val view = requireNotNull(Files.getFileAttributeView(path, AclFileAttributeView::class.java))
        view.acl = listOf(AclEntry.newBuilder().setType(ALLOW).setPrincipal(view.owner).setFlags(FILE_INHERIT)
            .setPermissions(EnumSet.allOf(AclEntryPermission::class.java)).build())
        return path
    }

    private fun assertClean(spool: Path) {
        // The lock marker has a stable name and persists across transport lifetimes.
        assertEquals(listOf(".import-session-list.lock"), Files.list(spool).use { it.map { path -> path.fileName.toString() }.toList() })
    }

    private fun HttpExchange.headers(status: Int, length: Long, mediaType: String = "application/json") {
        responseHeaders.set("Cache-Control", "no-store")
        responseHeaders.set("Content-Type", mediaType)
        sendResponseHeaders(status, length)
    }

    private fun HttpExchange.writePage() {
        headers(200, page.size.toLong())
        responseBody.use { it.write(page) }
    }

    private fun errorBody(code: String, trace: String) =
        """{"traceId":"$trace","retryable":false,"message":"요청을 처리할 수 없습니다.","code":"$code"}""".encodeToByteArray()

    private class Capture(
        private val output: OutputStream = OutputStream.nullOutputStream(),
        private val onAbort: () -> Unit = {},
    ) : StagedRelaySink {
        var response: Pair<Int, Long>? = null
            private set

        override fun begin(status: Int, length: Long): OutputStream {
            check(response == null)
            response = status to length
            return output
        }

        override fun abort() = onAbort()
    }

    private data class Response(
        val status: Int, val body: ByteArray, val length: Long = body.size.toLong(), val mediaType: String = "application/json",
    )

    private class Stall {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
    }

    private companion object {
        const val book = "9223372036854775807"
        const val traceId = "12345678901234567890123456789012"
        const val traceParent = "00-$traceId-1234567890123456-01"
        val credential = "A".repeat(43)
        val query = ImportSessionListPageDecoder.Request(book, page = 0, size = 1)
        val delegation = OwnerQueryDelegation("header.claims.signature", Instant.now().plusSeconds(600))
    }
}
