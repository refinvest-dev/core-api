package com.refinvest.core.tradingreview.adapter.reviewapi

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.lang.management.ManagementFactory
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ImportSessionListRelaySizingTest {
    @TempDir
    lateinit var directory: Path

    private val decoder = ImportSessionListPageDecoder()
    private val framing = OwnerResponseFraming(emptyMap(), maxBytes = maxBytes, successStatus = 200)

    @Test
    fun `empty pages and int64 counts are checked against the request`() {
        val query = ImportSessionListPageDecoder.Request(book, page = Int.MAX_VALUE, size = 100)
        fun page(total: String) = """{"items":[],"page":2147483647,"size":100,"total":$total}"""

        decoder.validate(page("42").byteInputStream(), query)
        decoder.validate(page("40000000000").byteInputStream(), query)
        for (invalid in listOf(
            page("9007199254740993"), page("9223372036854775808"), page("4.2"), page("42") + "{}",
            page("42").replace("\"size\":100", "\"size\":100,\"size\":100"),
        )) {
            assertThrows(Exception::class.java) { decoder.validate(invalid.byteInputStream(), query) }
        }
        val malformed = page("42").replace("\"items\"", "\"x\u00ff\"").toByteArray()
        malformed[malformed.indexOf(0xC3.toByte()) + 1] = 0
        assertThrows(Exception::class.java) { decoder.validate(malformed.inputStream(), query) }
    }

    @Test
    fun `failed validation never opens a source for forwarding`() {
        val query = ImportSessionListPageDecoder.Request(book, page = 0, size = 1)
        val raw = requireNotNull(javaClass.getResourceAsStream("/import-session-list-sizing.json"))
            .bufferedReader().use { it.readText() }
        val accepted = raw.replace("\"total\": 1", "\"total\": 9007199254740993").toByteArray()
        val actual = validateAndRelay(System.nanoTime(), query) { accepted.inputStream() }
        assertEquals(accepted.inputStream().use(::fingerprint), actual.body)

        val limited = ImportSessionListPageDecoder(ImportSessionListReadBudget(sessionTokens = 1))
        for ((validator, body) in listOf(decoder to raw.replace(book, "7"), limited to raw)) {
            var opens = 0
            assertThrows(IllegalArgumentException::class.java) {
                validateAndRelay(System.nanoTime(), query, validator) {
                    opens++
                    body.byteInputStream()
                }
            }
            assertEquals(1, opens)
        }
    }

    @Test
    fun `spool rejects over limit input before a relay can read it`() {
        val data = ByteArray(128)
        assertThrows(IllegalArgumentException::class.java) {
            writeBounded(data.inputStream(), OutputStream.nullOutputStream(), 127)
        }
        assertEquals(128L, writeBounded(data.inputStream(), OutputStream.nullOutputStream(), 128))
    }

    @Test
    fun `preserve captured pages over TLS with both storage methods`() {
        val source = System.getenv("TRADING_REVIEW_IMPORT_LIST_SAMPLES")
        val fixtures: Path
        val samples: Map<String, ImportSessionListPageDecoder.Request>
        if (source.isNullOrBlank()) {
            fixtures = directory
            requireNotNull(javaClass.getResourceAsStream("/import-session-list-sizing.json")).use {
                Files.copy(it, fixtures.resolve("ordinary.json"))
            }
            samples = mapOf("ordinary" to ImportSessionListPageDecoder.Request(book, page = 0, size = 1))
        } else {
            fixtures = Path.of(source)
            samples = linkedMapOf(
                "empty" to ImportSessionListPageDecoder.Request(book, page = 1, size = 100),
                "ordinary" to ImportSessionListPageDecoder.Request(book, page = 0, size = 20),
                "large" to ImportSessionListPageDecoder.Request(book, page = 0, size = 100),
            )
        }
        val files = samples.keys.associateWith { fixtures.resolve("$it.json") }
        val fingerprints = files.mapValues { (_, file) -> Files.newInputStream(file).use(::fingerprint) }

        TlsFixture(TlsFixture.identity(directory)) { exchange ->
            val file = files.getValue(exchange.requestURI.path.removePrefix("/"))
            exchange.responseHeaders.set("Cache-Control", "no-store")
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, Files.size(file))
            exchange.responseBody.use { Files.copy(file, it) }
        }.use { upstream ->
            HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .sslContext(tlsOptions(upstream).trustContext()).connectTimeout(Duration.ofSeconds(5)).build().use { client ->
                    for (storage in Storage.entries) {
                        for ((name, query) in samples) {
                            val request = HttpRequest.newBuilder(upstream.origin.resolve("/$name"))
                                .timeout(Duration.ofSeconds(60)).GET().build()
                            val expected = fingerprints.getValue(name)
                            if (name == "large") {
                                assertEquals(expected, receive(client, request, query, storage).body, "warmup altered bytes")
                            }

                            measure(storage, name, count = 1, expected) { receive(client, request, query, storage) }
                            if (name == "large") {
                                measure(storage, name, count = 2, expected) { receive(client, request, query, storage) }
                            }
                        }
                    }
                }
        }
    }

    private fun receive(
        client: HttpClient, request: HttpRequest, query: ImportSessionListPageDecoder.Request, storage: Storage,
    ): SampleRun {
        val started = System.nanoTime()
        return when (storage) {
            Storage.BUFFERED -> {
                val received = client.send(request) { info ->
                    framing.checkHeaders(info)
                    HttpResponse.BodySubscribers.limiting(HttpResponse.BodySubscribers.ofByteArray(), maxBytes.toLong())
                }
                val body: ByteArray = received.body()
                validateAndRelay(started, query) { ByteArrayInputStream(body) }
            }
            Storage.STAGED -> {
                val staged = Files.createTempFile(directory, "import-list-", ".json")
                try {
                    val received = client.send(request) { info ->
                        framing.checkHeaders(info)
                        HttpResponse.BodySubscribers.ofInputStream()
                    }
                    received.body().use { input ->
                        Files.newOutputStream(staged).use { output -> writeBounded(input, output, maxBytes.toLong()) }
                    }
                    validateAndRelay(started, query) { Files.newInputStream(staged) }
                } finally {
                    Files.delete(staged)
                }
            }
        }
    }

    private fun validateAndRelay(
        started: Long, query: ImportSessionListPageDecoder.Request,
        validator: ImportSessionListPageDecoder = decoder, open: () -> InputStream,
    ): SampleRun {
        val received = System.nanoTime()
        open().use { validator.validate(it, query) }
        val validated = System.nanoTime()
        val body = open().use(::fingerprint)
        val relayed = System.nanoTime()
        fun ms(from: Long, to: Long) = Duration.ofNanos(to - from).toMillis()
        return SampleRun(body, ms(started, received), ms(received, validated), ms(validated, relayed))
    }

    private fun measure(storage: Storage, name: String, count: Int, expected: Fingerprint, execute: () -> SampleRun) {
        val memory = ManagementFactory.getMemoryMXBean()
        System.gc()
        val baseline = memory.heapMemoryUsage.used
        val max = AtomicLong(baseline)
        val sampler = thread(name = "sizing-heap-sampler") {
            try {
                while (true) {
                    max.accumulateAndGet(memory.heapMemoryUsage.used, ::maxOf)
                    Thread.sleep(15)
                }
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        val ready = CountDownLatch(count)
        val release = CountDownLatch(1)
        val started = System.nanoTime()
        try {
            Executors.newVirtualThreadPerTaskExecutor().use { executor ->
                val requests = (1..count).map {
                    executor.submit<SampleRun> {
                        ready.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                        execute().also { assertEquals(expected, it.body, "relay did not preserve bytes") }
                    }
                }
                try {
                    check(ready.await(5, TimeUnit.SECONDS))
                } finally {
                    release.countDown()
                }
                val results = requests.map { it.get(90, TimeUnit.SECONDS) }
                val elapsed = Duration.ofNanos(System.nanoTime() - started).toMillis()
                max.accumulateAndGet(memory.heapMemoryUsage.used, ::maxOf)
                println("storage=$storage sample=$name count=$count bytes=${results.map { it.body.length }} " +
                    "elapsedMs=$elapsed peakHeapDeltaBytes=${max.get() - baseline} " +
                    "receiveMs=${results.map { it.receiveMs }} validateMs=${results.map { it.validateMs }} relayMs=${results.map { it.relayMs }}")
            }
        } finally {
            sampler.interrupt()
            sampler.join()
        }
    }

    private fun fingerprint(input: InputStream): Fingerprint {
        val digest = MessageDigest.getInstance("SHA-256")
        val sink = DigestOutputStream(OutputStream.nullOutputStream(), digest)
        val length = input.transferTo(sink)
        return Fingerprint(length, HexFormat.of().formatHex(digest.digest()))
    }

    private fun writeBounded(input: InputStream, output: OutputStream, limit: Long): Long {
        val buffer = ByteArray(64 shl 10)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) return total
            require(read.toLong() <= limit - total)
            output.write(buffer, 0, read)
            total += read
        }
    }

    private fun tlsOptions(upstream: TlsFixture) = OwnerMetadataHttpOptions(
        origin = upstream.origin, credential = { "A".repeat(43) }, rootCertificates = listOf(upstream.certificate),
        connectTimeout = Duration.ofSeconds(5), shutdownTimeout = Duration.ofSeconds(5), maxInFlight = 2,
    )

    private data class Fingerprint(val length: Long, val hash: String)
    private data class SampleRun(val body: Fingerprint, val receiveMs: Long, val validateMs: Long, val relayMs: Long)
    private enum class Storage { BUFFERED, STAGED }

    private companion object {
        const val maxBytes = ImportSessionListReadBudget.MAX_PAGE_BYTES
        const val book = "9223372036854775807"
    }
}
