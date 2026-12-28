package com.refinvest.core.config.ownerquery

import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelaySink
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.LedgerRevisionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.LedgerRevisionListProxyQuery
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.AnalysisProxyCommand
import com.nimbusds.jose.JWSObject
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.refinvest.importSessionListTestSocket
import com.refinvest.withImportSessionListServlet
import com.refinvest.withImportArtifactUploadServlet
import com.refinvest.uploadTestSocket
import com.refinvest.core.auth.port.inbound.authority.CheckMemberAuthorityCommand
import com.refinvest.core.auth.port.inbound.authority.MemberAuthorityUnavailableException
import com.refinvest.core.auth.port.outbound.member.CurrentMemberIdProvider
import com.refinvest.core.shared.kernel.member.MemberId
import com.refinvest.core.tradingreview.adapter.reviewapi.OwnerMetadataHttpClient
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResource
import com.refinvest.core.tradingreview.port.inbound.book.create.BookCreateProxyCommand
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResult
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerMetadataReader
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.sql.DataSource
import kotlin.test.*
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.*
import tools.jackson.databind.json.JsonMapper

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OwnerQueryPreparationTest {
    private lateinit var directory: Path
    private lateinit var signing: KeyPair
    private lateinit var certificate: X509Certificate
    private lateinit var tlsIdentity: KeyStore
    private val mapper = JsonMapper.builder().build()
    private val issuer = "https://issuer.invalid/owner-query"
    private val clock = Clock.systemUTC()
    private val member = CurrentMemberIdProvider { MemberId(9007199254740993) }
    private val primary = mock(DataSource::class.java)

    @BeforeAll
    fun inputs(@TempDir directory: Path) {
        this.directory = directory
        signing = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val executable = Path.of(System.getProperty("java.home"), "bin", if (System.getProperty("os.name").startsWith("Windows")) "keytool.exe" else "keytool")
        val store = directory.resolve("synthetic-ca.p12")
        val process = ProcessBuilder(executable.toString(), "-genkeypair", "-alias", "fixture", "-keystore", store.toString(),
            "-storetype", "PKCS12", "-storepass", "fixture-only", "-dname", "CN=synthetic-owner-query-ca", "-ext", "bc=ca:true",
            "-ext", "SAN=ip:127.0.0.1", "-validity", "2", "-keyalg", "RSA", "-keysize", "2048", "-noprompt")
            .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            error("Synthetic certificate generation timed out")
        }
        check(process.exitValue() == 0) { "Synthetic certificate generation failed" }
        val keys = KeyStore.getInstance("PKCS12").apply { Files.newInputStream(store).use { load(it, "fixture-only".toCharArray()) } }
        certificate = keys.getCertificate("fixture") as X509Certificate
        tlsIdentity = keys
    }

    private fun pem(label: String, bytes: ByteArray) = "-----BEGIN $label-----\n" +
        Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(bytes) + "\n-----END $label-----"

    private fun values(): MutableMap<String, Any> = linkedMapOf(
        "issuer" to issuer, "signingKid" to "synthetic-key", "privateKey" to pem("PRIVATE KEY", signing.private.encoded),
        "keys" to listOf(mapOf("issuer" to issuer, "kid" to "synthetic-key", "publicKey" to pem("PUBLIC KEY", signing.public.encoded))),
        "goOrigin" to "https://127.0.0.1:65534", "goCredential" to "A".repeat(43), "goRootCAs" to pem("CERTIFICATE", certificate.encoded),
        "authorityCredentials" to listOf("B".repeat(43), "C".repeat(43)), "requestTimeout" to "PT5S",
        "connectTimeout" to "PT1S", "shutdownTimeout" to "PT2S", "queryTimeoutSeconds" to 2, "maxInFlight" to 4,
    )

    private fun file(bytes: ByteArray = mapper.writeValueAsBytes(values())): Path =
        Files.createTempFile(directory, "snapshot-", ".json").also { Files.write(it, bytes) }

    private fun decode(bytes: ByteArray): OwnerQuerySnapshot =
        OwnerQuerySnapshot.decode(bytes, PreparationBudget(Duration.ofSeconds(10), System::nanoTime))

    private fun verifyBoundedClose(client: OwnerMetadataHttpClient) {
        val calls = mockingDetails(client).invocations.filter { it.method.name == "close" }
        assertEquals(1, calls.size)
        val budget = assertIs<Duration>(calls.single().arguments.single())
        assertTrue(budget >= Duration.ZERO && budget <= Duration.ofSeconds(2))
    }

    private fun rejected(bytes: ByteArray) {
        val error = assertFailsWith<OwnerQueryPreparationException> { decode(bytes) }
        assertEquals(OwnerQueryPreparationException.Stage.SNAPSHOT, error.stage)
        assertNull(error.cause)
        assertFalse(error.toString().contains(issuer))
        assertFalse(error.toString().contains("PRIVATE KEY"))
    }

    @Test
    fun `artifact relay sends the prefix over TLS before EOF and preserves verified wire bytes`(@TempDir temp: Path) {
        val media = "multipart/form-data; boundary=raw"
        val prefix = "--raw\r\nContent-Disposition: form-data; name=file\r\nContent-Type: text/csv\r\n\r\ntime,quantity\n".encodeToByteArray()
        val suffix = "2026-01-01,1\n\r\n--raw\r\nContent-Disposition: form-data; name=metadata\r\nContent-Type: application/json\r\n\r\n{}\r\n--raw--\r\n".encodeToByteArray()
        val traceId = "12345678901234567890123456789012"
        val traceParent = "00-$traceId-1234567890123456-01"
        val artifact = """{ "id":"73","importSessionId":"42","role":"TRADE_HISTORY","filename":null,"contentType":"text/csv","byteSize":28,"sha256":"${"a".repeat(64)}","dialectCandidate":"AUTO","detectedDialect":null,"schemaFingerprint":null,"uploadStatus":"UPLOADED","retentionStatus":"ACTIVE","rawReparseAvailable":true,"coverage":null,"rawExpiresAt":"2026-01-02T00:00:00Z","uploadedAt":"2026-01-01T00:00:00Z","deletedAt":null }""".encodeToByteArray()
        val early = CompletableFuture<ByteArray>()
        val tail = CompletableFuture<ByteArray>()
        val hits = AtomicInteger()
        val server = artifactServer { exchange ->
            hits.incrementAndGet()
            try {
                assertEquals("POST", exchange.requestMethod)
                assertEquals("/internal/trading-review/v1/import-sessions/42/artifacts", exchange.requestURI.toString())
                assertEquals(media, exchange.requestHeaders.getFirst("Content-Type"))
                assertEquals("upload-original", exchange.requestHeaders.getFirst("Idempotency-Key"))
                assertEquals("Bearer ${"A".repeat(43)}", exchange.requestHeaders.getFirst("Authorization"))
                assertNull(exchange.requestHeaders.getFirst("X-Owner-ID"))
                assertNull(exchange.requestHeaders.getFirst("baggage"))
                val trace = exchange.requestHeaders.getFirst("traceparent")
                assertTrue(trace.startsWith("00-$traceId-") && trace != traceParent)
                val token = JWSObject.parse(exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
                assertTrue(token.verify(RSASSAVerifier(signing.public as RSAPublicKey)))
                assertEquals("trading-review:import:upload", token.payload.toJSONObject()["scope"])
                assertEquals("9007199254740993", token.payload.toJSONObject()["sub"])
                early.complete(readUploadPrefix(exchange, prefix.size))
                tail.complete(exchange.requestBody.readAllBytes())
                exchange.responseHeaders.set("Content-Type", "application/json")
                exchange.responseHeaders.set("Cache-Control", "no-store")
                exchange.sendResponseHeaders(201, artifact.size.toLong())
                exchange.responseBody.write(artifact)
            } catch (error: Throwable) {
                early.completeExceptionally(error)
                tail.completeExceptionally(error)
                throw error
            }
        }

        try {
            withUploadRuntime(server, "PT6S") { runtime ->
                withImportArtifactUploadServlet(temp, runtime.importArtifactUploadProxy) { origin ->
                    uploadTestSocket(origin, prefix.size + suffix.size, media, traceParent).use { client ->
                        client.outputStream.write(prefix)
                        assertContentEquals(prefix, early.get(5, TimeUnit.SECONDS))
                        client.outputStream.write(suffix)
                        assertContentEquals(suffix, tail.get(5, TimeUnit.SECONDS))
                        val response = client.inputStream.readAllBytes().decodeToString()
                        assertTrue(response.startsWith("HTTP/1.1 201"), response.substringBefore("\r\n"))
                        assertEquals(artifact.decodeToString(), response.substringAfter("\r\n\r\n"))
                    }
                }
            }
        } finally {
            server.stop(0)
        }
        assertEquals(1, hits.get())
        verifyNoInteractions(primary)
    }

    @Test
    fun `artifact relay terminates a stalled or disconnected upload`(@TempDir temp: Path) {
        for (disconnect in listOf(false, true)) {
            val prefix = "--raw\r\n".encodeToByteArray()
            val reading = CountDownLatch(1)
            val terminated = CountDownLatch(1)
            val hits = AtomicInteger()
            val server = artifactServer { exchange ->
                hits.incrementAndGet()
                try {
                    if (readUploadPrefix(exchange, prefix.size).contentEquals(prefix)) reading.countDown()
                    exchange.requestBody.read()
                } catch (_: IOException) {
                    // Cancelling a partial HTTP/1.1 request can surface as a socket error.
                } finally {
                    terminated.countDown()
                }
            }
            try {
                withUploadRuntime(server, if (disconnect) "PT12S" else "PT3S") { runtime ->
                    val directory = Files.createDirectory(temp.resolve("upload-$disconnect"))
                    withImportArtifactUploadServlet(directory, runtime.importArtifactUploadProxy) { origin ->
                        val trace = "00-12345678901234567890123456789012-1234567890123456-01"
                        uploadTestSocket(origin, 1024, "multipart/form-data; boundary=raw", trace, resetOnClose = disconnect).use { client ->
                            client.outputStream.write(prefix)
                            assertTrue(reading.await(2, TimeUnit.SECONDS))
                            if (disconnect) {
                                client.close()
                            } else {
                                val response = client.inputStream.readAllBytes().decodeToString()
                                assertTrue(response.startsWith("HTTP/1.1 504"), response.substringBefore("\r\n"))
                                assertTrue(response.contains("REQUEST_DEADLINE_EXCEEDED"))
                            }
                            assertTrue(terminated.await(5, TimeUnit.SECONDS))
                        }
                    }
                }
            } finally {
                server.stop(0)
            }
            assertEquals(1, hits.get())
        }
        verifyNoInteractions(primary)
    }

    private fun readUploadPrefix(exchange: com.sun.net.httpserver.HttpExchange, size: Int): ByteArray =
        ByteArray(size).also { java.io.DataInputStream(exchange.requestBody).readFully(it) }

    private fun artifactServer(handler: (com.sun.net.httpserver.HttpExchange) -> Unit): HttpsServer {
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(tlsIdentity, "fixture-only".toCharArray())
        }
        return HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) })
            createContext("/") { exchange -> exchange.use(handler) }
            start()
        }
    }

    private fun withUploadRuntime(server: HttpsServer, requestTimeout: String, run: (OwnerQueryRuntime) -> Unit) {
        val input = values().apply {
            this["goOrigin"] = "https://127.0.0.1:${server.address.port}"
            this["requestTimeout"] = requestTimeout
        }
        val prepared = OwnerQueryPreparation.prepare(
            file(mapper.writeValueAsBytes(input)), primary, member, clock, Duration.ofSeconds(10),
            metadata = false, importArtifactUpload = true,
        )
        OwnerQueryRuntime(prepared, Duration.ofSeconds(3)).use { runtime ->
            runtime.start()
            run(runtime)
        }
    }

    @Test
    fun `explicit list capability pins snapshot and profile while remaining independent from metadata preparation`() {
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(tlsIdentity, "fixture-only".toCharArray())
        }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) })
        server.createContext("/") { exchange ->
            exchange.use {
                assertEquals("/internal/trading-review/v1/accounts?page=0&size=1", it.requestURI.toString())
                val token = it.requestHeaders.getFirst("X-RefInvest-User-Delegation")
                val verified = com.refinvest.core.auth.adapter.security.authority.NimbusAuthorityDelegationVerifier(
                    mapOf((issuer to "synthetic-key") to (signing.public as RSAPublicKey)),
                ).verify(token, "core-api", clock.instant())
                assertEquals("trading-review:owner:accounts:list", assertNotNull(verified).scope)
                assertEquals(9007199254740993, verified.subject)
                assertEquals("Bearer " + "A".repeat(43), it.requestHeaders.getFirst("Authorization"))
                it.responseHeaders.add("Content-Type", "application/json")
                it.responseHeaders.add("Cache-Control", "no-store")
                val body = """{"items":[{"id":"9007199254740993","venue":"BINANCE","displayName":"synthetic","status":"ACTIVE","createdAt":"2026-11-28T00:00:00Z"}],"page":0,"size":1,"total":9223372036854775807}""".toByteArray()
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        server.start()
        try {
            val path = file(mapper.writeValueAsBytes(values().apply { this["goOrigin"] = "https://127.0.0.1:${server.address.port}" }))
            var principals = 0
            val prepared = AccountListPreparation.prepare(path, CurrentMemberIdProvider { principals++; member.currentMemberId() }, clock, Duration.ofSeconds(10))
            prepared.use {
                Files.delete(path)
                val result = it.proxy.execute(com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery(0, 1, null, null))
                    .result.toCompletableFuture().get(10, TimeUnit.SECONDS)
                assertEquals(Long.MAX_VALUE, assertIs<com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult.Page>(result).total)
            }
            val result = prepared.proxy.execute(com.refinvest.core.tradingreview.port.inbound.ownerquery.AccountListQuery(0, 1, null, null))
                .result.toCompletableFuture().get(2, TimeUnit.SECONDS)
            assertEquals(com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,
                assertIs<com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult.Failure>(result).kind)
            assertEquals(1, principals)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `explicit Book capability pins its scope parent and closed lifetime without Main activation`() {
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(tlsIdentity, "fixture-only".toCharArray())
        }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) })
        server.createContext("/") { exchange ->
            exchange.use {
                assertEquals("/internal/trading-review/v1/accounts/9223372036854775806/books?page=0&size=1", it.requestURI.toString())
                val token = it.requestHeaders.getFirst("X-RefInvest-User-Delegation")
                val verified = com.refinvest.core.auth.adapter.security.authority.NimbusAuthorityDelegationVerifier(
                    mapOf((issuer to "synthetic-key") to (signing.public as RSAPublicKey)),
                ).verify(token, "core-api", clock.instant())
                assertEquals("trading-review:owner:books:list", assertNotNull(verified).scope)
                assertEquals(9007199254740993, verified.subject)
                assertEquals("Bearer " + "A".repeat(43), it.requestHeaders.getFirst("Authorization"))
                it.responseHeaders.add("Content-Type", "application/json")
                it.responseHeaders.add("Cache-Control", "no-store")
                val body = """{"items":[{"id":"9007199254740993","tradingAccountId":"9223372036854775806","venue":"BINANCE","productFamily":"LINEAR_PERPETUAL","positionMode":"ONE_WAY","settlementAsset":"USDT","reviewTimezone":"Asia/Seoul","status":"ACTIVE","createdAt":"2026-11-28T00:00:00Z"}],"page":0,"size":1,"total":9223372036854775807}""".toByteArray()
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        server.start()
        try {
            val path = file(mapper.writeValueAsBytes(values().apply { this["goOrigin"] = "https://127.0.0.1:${server.address.port}" }))
            var principals = 0
            val prepared = BookListPreparation.prepare(path, CurrentMemberIdProvider { principals++; member.currentMemberId() }, clock, Duration.ofSeconds(10))
            prepared.use {
                Files.delete(path)
                val result = it.proxy.execute(com.refinvest.core.tradingreview.port.inbound.ownerquery.BookListQuery(9223372036854775806, 0, 1, null, null))
                    .result.toCompletableFuture().get(10, TimeUnit.SECONDS)
                assertEquals(Long.MAX_VALUE, assertIs<com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult.Page>(result).total)
            }
            val result = prepared.proxy.execute(com.refinvest.core.tradingreview.port.inbound.ownerquery.BookListQuery(9223372036854775806, 0, 1, null, null))
                .result.toCompletableFuture().get(2, TimeUnit.SECONDS)
            assertEquals(com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,
                assertIs<com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult.Failure>(result).kind)
            assertEquals(1, principals)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `selected preparation shares trust and builds only requested operations`() {
        val path = file()
        OwnerQueryPreparation.prepare(path, primary, member, clock, Duration.ofSeconds(10), metadata = false, accountList = true).use { prepared ->
            Files.delete(path)
            assertNotNull(prepared.accountListProxy)
            assertFails { prepared.issuer.execute() }
            val request = OwnerMetadataReader.Request(OwnerMetadataResource.ACCOUNT, "1", null, null)
            val denied = prepared.reader.read(request, OwnerQueryDelegation("unused", clock.instant().plusSeconds(60)), Duration.ofSeconds(1))
                .result.toCompletableFuture().join()
            assertEquals(com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,
                assertIs<OwnerMetadataResult.Failure>(denied).kind)
            assertTrue(prepared.authorityCaller.accepts("B".repeat(43)))
        }
        OwnerQueryPreparation.prepare(file(), primary, member, clock, Duration.ofSeconds(10), metadata = true, accountList = true).use { prepared ->
            assertNotNull(prepared.accountListProxy)
            assertTrue(prepared.issuer.execute().compactToken.isNotEmpty())
        }
        assertEquals(OwnerQueryPreparationException.Stage.INPUT, assertFailsWith<OwnerQueryPreparationException> {
            OwnerQueryPreparation.prepare(Path.of("missing-unselected.json"), primary, member, clock, Duration.ofSeconds(10), metadata = false, accountList = false)
        }.stage)
        verifyNoInteractions(primary)
    }

    @TestFactory
    fun `closed shape and typed budgets reject malformed snapshots`(): List<DynamicTest> {
        val mutations: List<Pair<String, (MutableMap<String, Any>) -> Unit>> = listOf(
            "unknown" to { it["unknown"] = "secret" },
            "case" to { it["Issuer"] = it.remove("issuer")!! },
            "missing" to { it.remove("issuer"); Unit },
            "null" to { it["issuer"] = mapper.nullNode() },
            "scalar type" to { it["issuer"] = 7 },
            "fraction" to { it["queryTimeoutSeconds"] = 1.5 },
            "number overflow" to { it["maxInFlight"] = Long.MAX_VALUE },
            "zero query" to { it["queryTimeoutSeconds"] = 0 },
            "query exceeds request" to { it["queryTimeoutSeconds"] = 6 },
            "zero admission" to { it["maxInFlight"] = 0 },
            "excess admission" to { it["maxInFlight"] = 257 },
            "zero budget" to { it["requestTimeout"] = "PT0S" },
            "over budget" to { it["requestTimeout"] = "PT61S" },
            "overflow budget" to { it["requestTimeout"] = "PT99999999999999999999S" },
            "unitless budget" to { it["requestTimeout"] = "5" },
            "connect exceeds request" to { it["connectTimeout"] = "PT6S" },
            "negative cleanup" to { it["shutdownTimeout"] = "PT-1S" },
            "http" to { it["goOrigin"] = "http://127.0.0.1" },
            "userinfo" to { it["goOrigin"] = "https://user:secret@127.0.0.1" },
            "path" to { it["goOrigin"] = "https://127.0.0.1/path" },
            "query" to { it["goOrigin"] = "https://127.0.0.1?secret" },
            "fragment" to { it["goOrigin"] = "https://127.0.0.1#secret" },
            "credential format" to { it["goCredential"] = "short" },
            "credential reuse" to { it["goCredential"] = "B".repeat(43) },
            "duplicate credential" to { it["authorityCredentials"] = listOf("B".repeat(43), "B".repeat(43)) },
            "too many credentials" to { it["authorityCredentials"] = listOf("B".repeat(43), "C".repeat(43), "D".repeat(43)) },
            "empty credentials" to { it["authorityCredentials"] = emptyList<String>() },
            "missing signing key" to { it["signingKid"] = "absent" },
            "empty keys" to { it["keys"] = emptyList<Any>() },
            "duplicate identity" to { it["keys"] = List(2) { values().getValue("keys").let { v -> (v as List<*>)[0] } } },
            "excess keys" to { it["keys"] = List(33) { values().getValue("keys").let { v -> (v as List<*>)[0] } } },
            "bad private PEM" to { it["privateKey"] = "sensitive malformed key" },
            "bad CA" to { it["goRootCAs"] = "sensitive invalid certificate" },
            "duplicate CA" to { it["goRootCAs"] = it["goRootCAs"].toString() + "\n" + it["goRootCAs"] },
        )
        return mutations.map { (name, change) -> DynamicTest.dynamicTest(name) {
            val input = values()
            change(input)
            rejected(mapper.writeValueAsBytes(input))
        } }
    }

    @Test
    fun `duplicate keys trailing JSON and malformed UTF8 are rejected`() {
        val valid = mapper.writeValueAsString(values())
        rejected((valid.dropLast(1) + ",\"issuer\":\"other\"}").toByteArray())
        rejected((valid + " {}").toByteArray())
        rejected(byteArrayOf(0xc3.toByte(), 0x28))
        rejected(ByteArray(65537) { 32 })
        rejected(valid.replace("\"kid\":\"synthetic-key\"", "\"kid\":\"synthetic-key\",\"kid\":\"other\"").toByteArray())
        rejected(valid.replace("\"publicKey\":", "\"PublicKey\":").toByteArray())
        rejected(valid.replace(issuer, "bad\\uD800").toByteArray())
    }

    @Test
    fun `mismatched software key is refused without disclosing provider errors`() {
        val other = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        rejected(mapper.writeValueAsBytes(values().apply { this["privateKey"] = pem("PRIVATE KEY", other.private.encoded) }))
    }

    @Test
    fun `file gone after preparation preserves issuer and caller snapshot without DB probing`() {
        val path = file()
        val client = mock(OwnerMetadataHttpClient::class.java)
        val prepared = OwnerQueryPreparation.prepare(path, primary, member, clock, Duration.ofSeconds(10), System::nanoTime) { options ->
            assertEquals("A".repeat(43), options.credential())
            assertEquals(1, options.rootCertificates!!.size)
            client
        }
        Files.delete(path)
        try {
            val one = prepared.issuer.execute()
            val two = prepared.issuer.execute()
            val signed = JWSObject.parse(one.compactToken)
            assertTrue(signed.verify(RSASSAVerifier(signing.public as RSAPublicKey)))
            val claims = signed.payload.toJSONObject()
            assertEquals("9007199254740993", claims["sub"])
            assertEquals(60L, one.expiresAt.epochSecond - one.issuedAt.epochSecond)
            assertNotEquals(claims["jti"], JWSObject.parse(two.compactToken).payload.toJSONObject()["jti"])
            assertTrue(prepared.authorityCaller.accepts("B".repeat(43)))
            assertTrue(prepared.authorityCaller.accepts("C".repeat(43)))
            assertFalse(prepared.authorityCaller.accepts("A".repeat(43)))
            assertEquals("PreparedOwnerQuery(redacted)", prepared.toString())
            assertEquals(Duration.ofSeconds(5), prepared.requestTimeout)
            verifyNoInteractions(primary)
            assertFailsWith<MemberAuthorityUnavailableException> {
                prepared.authority.execute(CheckMemberAuthorityCommand(one.compactToken, "core-api", "a".repeat(32)))
            }
        } finally {
            prepared.close()
            prepared.close()
        }
        verifyBoundedClose(client)
    }

    @Test
    fun `late expiry closes created client but never borrowed datasource`() {
        val path = file()
        val source = mock(DataSource::class.java)
        val client = mock(OwnerMetadataHttpClient::class.java)
        var nanos = 0L
        val error = assertFailsWith<OwnerQueryPreparationException> {
            OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ofSeconds(1), { nanos }) {
                nanos = 1_000_000_000
                client
            }
        }
        assertEquals(OwnerQueryPreparationException.Stage.DEADLINE, error.stage)
        verifyBoundedClose(client)
        verifyNoInteractions(source)
    }

    @Test
    fun `invalid budget input factory and cleanup errors have safe distinct stages`() {
        val source = mock(DataSource::class.java)
        val path = file()
        assertEquals(OwnerQueryPreparationException.Stage.INPUT, assertFailsWith<OwnerQueryPreparationException> {
            OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ZERO)
        }.stage)
        val failure = assertFailsWith<OwnerQueryPreparationException> {
            OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ofSeconds(10), System::nanoTime) {
                error("sensitive factory cause $path")
            }
        }
        assertEquals(OwnerQueryPreparationException.Stage.CAPABILITIES, failure.stage)
        assertNull(failure.cause)
        assertFalse(failure.message!!.contains(path.toString()))
        val contaminated = assertFailsWith<OwnerQueryPreparationException> {
            OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ofSeconds(10), System::nanoTime) {
                throw OwnerQueryPreparationException(OwnerQueryPreparationException.Stage.CAPABILITIES).apply {
                    addSuppressed(IllegalStateException("sensitive suppressed path"))
                }
            }
        }
        assertTrue(contaminated.suppressed.isEmpty())

        val client = mock(OwnerMetadataHttpClient::class.java) { invocation ->
            if (invocation.method.name == "close") throw IllegalStateException("sensitive cleanup cause")
            null
        }
        val prepared = OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ofSeconds(10), System::nanoTime) { client }
        val cleanup = assertFailsWith<OwnerQueryPreparationException> { prepared.close() }
        assertEquals(OwnerQueryPreparationException.Stage.CLEANUP, cleanup.stage)
        assertNull(cleanup.cause)
        prepared.close()
        verifyBoundedClose(client)
        verifyNoInteractions(source)
    }

    @Test
    fun `bounded file rejects relative directory oversized and missing inputs without cause`() {
        for (path in listOf(Path.of("relative-secret.json"), directory, directory.resolve("absent-secret.json"), file(ByteArray(65537)))) {
            val error = assertFailsWith<OwnerQueryPreparationException> {
                OwnerQueryPreparation.prepare(path, primary, member, clock, Duration.ofSeconds(10))
            }
            assertEquals(OwnerQueryPreparationException.Stage.INPUT, error.stage)
            assertNull(error.cause)
            assertFalse(error.message!!.contains(path.toString()))
        }
    }

    @Test
    fun `real client preparation never acquires datasource and has an owned close`() {
        val source = mock(DataSource::class.java)
        OwnerQueryPreparation.prepare(file(), source, member, clock, Duration.ofSeconds(10)).use { prepared ->
            assertIs<OwnerMetadataHttpClient>(prepared.reader)
            prepared.issuer.execute()
            verifyNoInteractions(source)
        }
        verifyNoInteractions(source)
    }

    @Test
    fun `input byte mutation does not change the prepared snapshot`() {
        val bytes = mapper.writeValueAsBytes(values())
        val snapshot = decode(bytes)
        bytes.fill(0)
        assertTrue(snapshot.authorityCaller.accepts("B".repeat(43)))
        assertEquals("A".repeat(43), snapshot.clientOptions.credential())
        assertEquals("OwnerQuerySnapshot(redacted)", snapshot.toString())
    }

    @Test
    fun `interrupted cleanup and preparation preserve interrupt status without raw cause`() {
        val source = mock(DataSource::class.java)
        val path = file()
        val client = mock(OwnerMetadataHttpClient::class.java) { invocation ->
            if (invocation.method.name == "close") throw InterruptedException("sensitive provider interruption")
            null
        }
        val prepared = OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ofSeconds(10), System::nanoTime) { client }
        try {
            val error = assertFailsWith<OwnerQueryPreparationException> { prepared.close() }
            assertEquals(OwnerQueryPreparationException.Stage.CLEANUP, error.stage)
            assertTrue(Thread.currentThread().isInterrupted)
            assertNull(error.cause)
            assertTrue(error.suppressed.isEmpty())
        } finally {
            Thread.interrupted()
        }
        try {
            val error = assertFailsWith<OwnerQueryPreparationException> {
                OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ofSeconds(10), System::nanoTime) {
                    throw InterruptedException("sensitive preparation interruption")
                }
            }
            assertEquals(OwnerQueryPreparationException.Stage.CAPABILITIES, error.stage)
            assertTrue(Thread.currentThread().isInterrupted)
            assertNull(error.cause)
        } finally {
            Thread.interrupted()
        }
        verifyNoInteractions(source)
    }

    @Test
    fun `prepared real TLS client works after deleting its source file`() {
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(tlsIdentity, "fixture-only".toCharArray())
        }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) })
        server.createContext("/") { exchange ->
            exchange.use {
                assertEquals("/internal/trading-review/v1/accounts/9007199254740993", it.requestURI.path)
                assertEquals("Bearer " + "A".repeat(43), it.requestHeaders.getFirst("Authorization"))
                assertNotNull(it.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
                assertNull(it.requestHeaders.getFirst("Baggage"))
                it.responseHeaders.add("Content-Type", "application/json")
                it.responseHeaders.add("Cache-Control", "no-store")
                val body = """{"id":"9007199254740993","venue":"BINANCE","displayName":"synthetic","status":"ACTIVE","createdAt":"2026-11-27T00:00:00Z"}""".toByteArray()
                it.sendResponseHeaders(200, body.size.toLong())
                it.responseBody.write(body)
            }
        }
        server.start()
        val source = mock(DataSource::class.java)
        try {
            val path = file(mapper.writeValueAsBytes(values().apply { this["goOrigin"] = "https://127.0.0.1:${server.address.port}" }))
            OwnerQueryPreparation.prepare(path, source, member, clock, Duration.ofSeconds(10)).use { prepared ->
                Files.delete(path)
                val issued = prepared.issuer.execute()
                val request = OwnerMetadataReader.Request(OwnerMetadataResource.ACCOUNT, "9007199254740993",
                    "00-12345678901234567890123456789012-1234567890123456-01", null)
                val call = prepared.reader.read(request, OwnerQueryDelegation(issued.compactToken, issued.expiresAt), prepared.requestTimeout)
                assertEquals("9007199254740993", assertIs<OwnerMetadataResult.Account>(call.result.toCompletableFuture().get(10, TimeUnit.SECONDS)).id)
            }
            verifyNoInteractions(source)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `prepared Account POST signs its dedicated profile and never resends after a lost reply`() {
        val count = java.util.concurrent.atomic.AtomicInteger()
        val raw = java.util.concurrent.atomic.AtomicReference<ByteArray>()
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(tlsIdentity, "fixture-only".toCharArray())
        }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) })
        server.createContext("/internal/trading-review/v1/accounts") { exchange ->
            exchange.use {
                assertEquals("POST", it.requestMethod)
                assertEquals("Bearer " + "A".repeat(43), it.requestHeaders.getFirst("Authorization"))
                assertEquals("same.Key", it.requestHeaders.getFirst("Idempotency-Key"))
                val token = JWSObject.parse(it.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
                assertTrue(token.verify(RSASSAVerifier(signing.public as RSAPublicKey)))
                val claims = token.payload.toJSONObject()
                assertEquals("refinvest:trading-review:account-book:v1", claims["aud"])
                assertEquals("trading-review:owner:accounts:create", claims["scope"])
                assertEquals("9007199254740993", claims["sub"])
                val body = mapper.readValue(it.requestBody, Map::class.java)
                assertEquals(mapOf("venue" to "BINANCE", "displayName" to " 원문 😀 "), body)

                if (count.incrementAndGet() == 1) {
                    val trace = it.requestHeaders.getFirst("traceparent").split('-')[1]
                    val response = """{ "message":"계정 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.", "code":"CREATE_ACCOUNT_OUTCOME_UNKNOWN","traceId":"$trace","retryable":true }""".toByteArray()
                    raw.set(response)
                    it.responseHeaders.add("Content-Type", "application/json")
                    it.responseHeaders.add("Cache-Control", "no-store")
                    it.sendResponseHeaders(503, response.size.toLong())
                    it.responseBody.write(response)
                }
                // The second initiated request loses its reply after the server received the full command.
            }
        }
        server.start()
        try {
            val path = file(mapper.writeValueAsBytes(values().apply { this["goOrigin"] = "https://127.0.0.1:${server.address.port}" }))
            val command = com.refinvest.core.tradingreview.port.inbound.account.create.AccountCreateProxyCommand(
                "BINANCE", " 원문 😀 ", "same.Key", "00-12345678901234567890123456789012-1234567890123456-01", null,
            )
            AccountCreatePreparation.prepare(path, member, clock, Duration.ofSeconds(10)).use { prepared ->
                val first = assertIs<com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult.Relay>(
                    prepared.proxy.execute(command).result.toCompletableFuture().get(10, TimeUnit.SECONDS),
                )
                assertEquals(503, first.status)
                assertContentEquals(raw.get(), first.body)
                val lost = assertIs<com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult.Failure>(
                    prepared.proxy.execute(command).result.toCompletableFuture().get(10, TimeUnit.SECONDS),
                )
                assertEquals(com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, lost.kind)
                assertEquals(2, count.get())
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `each prepared analysis operation signs only its own scope`() {
        val seen = AtomicReference<Map<String, Any>>()
        val body = """{"code":"RESOURCE_NOT_FOUND","message":"요청을 처리할 수 없습니다.","traceId":"%s","retryable":false}"""
        val server = artifactServer { exchange ->
            val token = JWSObject.parse(exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            check(token.verify(RSASSAVerifier(signing.public as RSAPublicKey)))
            seen.set(token.payload.toJSONObject())
            val response = body.format(exchange.requestHeaders.getFirst("traceparent").split('-')[1]).toByteArray()
            exchange.requestBody.readAllBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(404, response.size.toLong())
            exchange.responseBody.write(response)
        }
        val requests = mapOf(
            "admit" to AnalysisRequest.Admit("51", """{"analysisConfig":{}}""".toByteArray(), "key-1"),
            "run:read" to AnalysisRequest.RunRead("71"), "runs:list" to AnalysisRequest.RunsList(31, 0, 20),
            "review:read" to AnalysisRequest.ReviewRead("71"), "metric:read" to AnalysisRequest.MetricRead("71", "M"),
            "metric-pairs:list" to AnalysisRequest.MetricPairsList("71", "M", 0, 20),
            "review-units:list" to AnalysisRequest.ReviewUnitsList("71", 0, 20, null, null),
            "review-unit:read" to AnalysisRequest.ReviewUnitRead("71", "unit-1"),
            "review-unit-evidence:read" to AnalysisRequest.ReviewUnitEvidenceRead("71", "unit-1", 0, 20),
        )
        assertEquals(AnalysisOperation.entries.toSet(), requests.values.map { it.operation }.toSet())
        try {
            val path = file(mapper.writeValueAsBytes(values().apply { this["goOrigin"] = "https://127.0.0.1:${server.address.port}" }))
            OwnerQueryPreparation.prepare(path, primary, member, clock, Duration.ofSeconds(10), metadata = false, accountList = false,
                analysis = AnalysisOperation.entries.toSet()).use { prepared ->
                for ((scope, request) in requests) {
                    val proxy = prepared.analysisProxies.getValue(request.operation)
                    val relay = assertIs<AnalysisRelayResult.Relay>(proxy.execute(AnalysisProxyCommand(request,
                        "00-12345678901234567890123456789012-1234567890123456-01", null)).result.toCompletableFuture().get(10, TimeUnit.SECONDS), scope)
                    assertEquals(404, relay.status)
                    assertEquals("refinvest:trading-review:analysis:v1", seen.get()["aud"])
                    assertEquals("trading-review:analysis:$scope", seen.get()["scope"])
                    assertEquals("9007199254740993", seen.get()["sub"])
                    assertEquals(mapOf("sub" to "core-api"), seen.get()["act"])
                }
                prepared.close()
                val closed = prepared.analysisProxies.getValue(AnalysisOperation.RUN_READ)
                    .execute(AnalysisProxyCommand(AnalysisRequest.RunRead("71"), null, null)).result.toCompletableFuture().join()
                assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE, assertIs<AnalysisRelayResult.Failure>(closed).kind)
            }
            OwnerQueryPreparation.prepare(file(), primary, member, clock, Duration.ofSeconds(10), metadata = false, accountList = false,
                analysis = setOf(AnalysisOperation.RUN_READ)).use { prepared ->
                assertEquals(setOf(AnalysisOperation.RUN_READ), prepared.analysisProxies.keys)
                assertNull(prepared.accountListProxy)
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `each prepared LedgerRevision read signs only its own scope`() {
        val seen = AtomicReference<Pair<Map<String, Any>, String>>()
        val server = artifactServer { exchange ->
            val token = JWSObject.parse(exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            check(token.verify(RSASSAVerifier(signing.public as RSAPublicKey)))
            seen.set(token.payload.toJSONObject() to exchange.requestURI.toString())
            val trace = exchange.requestHeaders.getFirst("traceparent").split('-')[1]
            val response = """{"code":"RESOURCE_NOT_FOUND","message":"요청을 처리할 수 없습니다.","traceId":"$trace","retryable":false}""".toByteArray()
            exchange.requestBody.readAllBytes()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(404, response.size.toLong())
            exchange.responseBody.write(response)
        }
        val spool = createImportSessionListTestSpool(Files.createTempDirectory(directory, "ledger-list-"))
        val id = "3f2a9c10-5b7e-4d21-9a44-0c1d2e3f4a5b"
        fun assertSigned(scope: String, target: String) {
            val (claims, uri) = seen.get()
            assertEquals("refinvest:trading-review:ledger:v1", claims["aud"])
            assertEquals("trading-review:ledger:$scope", claims["scope"])
            assertEquals("9007199254740993", claims["sub"])
            assertEquals(mapOf("sub" to "core-api"), claims["act"])
            assertEquals("/internal/trading-review/v1/$target", uri)
        }
        try {
            val path = file(mapper.writeValueAsBytes(values().apply { this["goOrigin"] = "https://127.0.0.1:${server.address.port}" }))
            OwnerQueryPreparation.prepare(path, primary, member, clock, Duration.ofSeconds(10), metadata = false,
                ledgerRevisionGet = true, ledgerRevisionList = RelayStaging(spool, 8192, 8192)).use { prepared ->
                val single = requireNotNull(prepared.ledgerRevisionGetProxy).execute(LedgerRevisionGetProxyQuery(id, null, null))
                assertEquals(404, assertIs<LedgerRevisionRelayResult.Relay>(single.result.toCompletableFuture().get(10, TimeUnit.SECONDS)).status)
                assertSigned("revision:read", "ledger-revisions/$id")

                val list = requireNotNull(prepared.ledgerRevisionListProxy)
                val status = AtomicReference<Int>()
                assertNull(list.execute(LedgerRevisionListProxyQuery(42, 1, 5, null, null)).send(object : StagedRelaySink {
                    override fun begin(status0: Int, length: Long) = java.io.OutputStream.nullOutputStream().also { status.set(status0) }
                    override fun abort() = Unit
                }))
                assertEquals(404, status.get())
                assertSigned("revisions:list", "books/42/ledger-revisions?page=1&size=5")

                // An input that cannot be relayed is refused before it is signed.
                seen.set(null)
                val refused = requireNotNull(prepared.ledgerRevisionGetProxy).execute(LedgerRevisionGetProxyQuery(id.uppercase(), null, null))
                assertEquals(OwnerMetadataFailure.INVALID_REQUEST,
                    assertIs<LedgerRevisionRelayResult.Failure>(refused.result.toCompletableFuture().join()).kind)
                assertNull(seen.get())
            }
            // The closed preparation gave its staging directory back.
            OwnerQueryPreparation.prepare(path, primary, member, clock, Duration.ofSeconds(10), metadata = false,
                ledgerRevisionList = RelayStaging(spool, 8192, 8192)).use { assertNull(it.ledgerRevisionGetProxy) }
            OwnerQueryPreparation.prepare(file(), primary, member, clock, Duration.ofSeconds(10), metadata = false, ledgerRevisionGet = true).use {
                assertNull(it.ledgerRevisionListProxy)
                assertTrue(it.analysisProxies.isEmpty())
            }
        } finally {
            server.stop(0)
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `prepared Book POST signs its scoped token and relays bytes without replaying a lost reply`() {
        val count = AtomicInteger()
        val parentId = 9223372036854775806L
        val endpoint = "/internal/trading-review/v1/accounts/$parentId/books"
        val originalTrace = "00-12345678901234567890123456789012-1234567890123456-01"
        val traceId = originalTrace.split('-')[1]
        val book = """{ "id":"9223372036854775807","tradingAccountId":"$parentId","venue":"BINANCE","productFamily":"LINEAR_PERPETUAL","positionMode":"ONE_WAY","settlementAsset":"USDT","reviewTimezone":"SystemV/EST5","status":"ACTIVE","createdAt":"2026-11-30T00:00:00.000001Z" }""".toByteArray()
        val unknown = """{ "message":"Book 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.","code":"CREATE_BOOK_OUTCOME_UNKNOWN","traceId":"$traceId","retryable":true }""".toByteArray()
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(tlsIdentity, "fixture-only".toCharArray())
        }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) })
        server.createContext(endpoint) { exchange ->
            exchange.use {
                assertEquals("POST", it.requestMethod)
                assertEquals(endpoint, it.requestURI.toString())
                assertEquals("Bearer " + "A".repeat(43), it.requestHeaders.getFirst("Authorization"))
                assertEquals("same.Key", it.requestHeaders.getFirst("Idempotency-Key"))
                val outgoing = it.requestHeaders.getFirst("traceparent")
                assertEquals(traceId, outgoing.split('-')[1])
                assertNotEquals(originalTrace, outgoing)
                assertNull(it.requestHeaders.getFirst("baggage"))

                val token = JWSObject.parse(it.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
                assertTrue(token.verify(RSASSAVerifier(signing.public as RSAPublicKey)))
                val claims = token.payload.toJSONObject()
                assertEquals("refinvest:trading-review:account-book:v1", claims["aud"])
                assertEquals("trading-review:owner:books:create", claims["scope"])
                assertEquals("9007199254740993", claims["sub"])
                assertEquals(mapOf("sub" to "core-api"), claims["act"])

                val body = mapper.readValue(it.requestBody, Map::class.java)
                assertEquals(mapOf("displayName" to " 원문 😀 ", "productFamily" to "LINEAR_PERPETUAL",
                    "positionMode" to "ONE_WAY", "settlementAsset" to "USDT", "reviewTimezone" to "SystemV/EST5"), body)
                val call = count.incrementAndGet()
                if (call <= 2) {
                    val response = if (call == 1) book else unknown
                    it.responseHeaders.add("Content-Type", "application/json")
                    it.responseHeaders.add("Cache-Control", "no-store")
                    it.sendResponseHeaders(if (call == 1) 201 else 503, response.size.toLong())
                    it.responseBody.write(response)
                }
            }
        }
        server.start()
        try {
            val snapshot = file(mapper.writeValueAsBytes(values().apply { this["goOrigin"] = "https://127.0.0.1:${server.address.port}" }))
            val command = BookCreateProxyCommand(parentId, " 원문 😀 ", "LINEAR_PERPETUAL", "ONE_WAY", "USDT", "SystemV/EST5",
                "same.Key", originalTrace, null)
            BookCreatePreparation.prepare(snapshot, member, clock, Duration.ofSeconds(10)).use { prepared ->
                for ((code, raw) in listOf(201 to book, 503 to unknown)) {
                    val reply = assertIs<BookCreateResult.Relay>(prepared.proxy.execute(command).result.toCompletableFuture().get(10, TimeUnit.SECONDS))
                    assertEquals(code, reply.status)
                    assertContentEquals(raw, reply.body)
                }
                val lost = assertIs<BookCreateResult.Failure>(prepared.proxy.execute(command).result.toCompletableFuture().get(10, TimeUnit.SECONDS))
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR, lost.kind)
                assertEquals(3, count.get())
            }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `public ImportSession list uses its signed profile and cleans staging after a disconnected client`() {
        val fixture = Files.createTempDirectory(directory, "import-list-")
        val spool = createImportSessionListTestSpool(fixture)
        val body = """{ "items": [], "size": 20, "page": 0, "total": 0 }""".encodeToByteArray()
        val observedScope = AtomicReference<Pair<String?, String?>>()
        val stalled = CountDownLatch(1)
        val release = CountDownLatch(1)
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(tlsIdentity, "fixture-only".toCharArray())
        }
        val server = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.httpsConfigurator = HttpsConfigurator(SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, null) })
        Executors.newVirtualThreadPerTaskExecutor().use { executor ->
            server.executor = executor
            server.createContext("/internal/trading-review/v1/books/42/imports") { exchange ->
                exchange.use {
                    val token = JWSObject.parse(it.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
                    assertTrue(token.verify(RSASSAVerifier(signing.public as RSAPublicKey)))
                    val claims = token.payload.toJSONObject()
                    assertEquals("refinvest:trading-review:import:v1", claims["aud"])
                    assertEquals("9007199254740993", claims["sub"])
                    observedScope.set(claims["scope"]?.toString() to it.requestURI.rawQuery)
                    it.responseHeaders.set("Content-Type", "application/json")
                    it.responseHeaders.set("Cache-Control", "no-store")
                    it.sendResponseHeaders(200, body.size.toLong())
                    try {
                        if (it.requestURI.rawQuery == "page=1&size=20") {
                            it.responseBody.write(body, 0, 1)
                            it.responseBody.flush()
                            stalled.countDown()
                            check(release.await(12, TimeUnit.SECONDS))
                        } else {
                            it.responseBody.write(body)
                        }
                    } catch (_: IOException) {
                        // The test disconnects the client while the upstream is still waiting.
                    }
                }
            }
            server.start()
            try {
                val path = file(mapper.writeValueAsBytes(values().apply {
                    this["goOrigin"] = "https://127.0.0.1:${server.address.port}"
                    this["requestTimeout"] = "PT4S"
                }))
                val prepared = OwnerQueryPreparation.prepare(path, primary, member, clock, Duration.ofSeconds(10),
                    metadata = false, importSessionList = RelayStaging(spool, 8192, 8192))
                OwnerQueryRuntime(prepared, Duration.ofSeconds(5)).use { runtime ->
                    runtime.start()
                    val observedCall = AtomicReference<StagedRelayCall>()
                    val relay = ProxyImportSessionListUseCase { query ->
                        runtime.importSessionListProxy.execute(query).also(observedCall::set)
                    }
                    withImportSessionListServlet(fixture, relay) { origin ->
                        val route = "/trading-books/42/imports"
                        HttpClient.newHttpClient().use { browser ->
                            fun get() = browser.send(HttpRequest.newBuilder(URI("$origin$route")).timeout(Duration.ofSeconds(8))
                                .header("X-RefInvest-User-Delegation", "browser-value").GET().build(), HttpResponse.BodyHandlers.ofByteArray())
                            val first = get()
                            assertEquals(200, first.statusCode())
                            assertContentEquals(body, first.body())
                            assertEquals("trading-review:import:sessions:list" to "page=0&size=20", observedScope.get())

                            importSessionListTestSocket(origin, "$route?page=1").use {
                                assertTrue(stalled.await(5, TimeUnit.SECONDS))
                            }
                            observedCall.get().completion.toCompletableFuture().get(6, TimeUnit.SECONDS)
                            assertEquals(listOf(".import-session-list.lock"), Files.list(spool).use {
                                it.map { file -> file.fileName.toString() }.toList()
                            })
                            assertContentEquals(body, get().body())
                        }
                    }
                }
            } finally {
                release.countDown()
                server.stop(0)
            }
        }
        verifyNoInteractions(primary)
    }

    @Test
    fun `platform-specific filesystem aliases are refused`() {
        val target = Files.createDirectory(directory.resolve("junction-target"))
        val path = target.resolve("snapshot.json")
        Files.write(path, mapper.writeValueAsBytes(values()))
        val alias = directory.resolve("junction-alias")
        val windows = System.getProperty("os.name").startsWith("Windows")
        if (windows) {
            val process = ProcessBuilder("cmd.exe", "/d", "/c", "mklink", "/J", alias.toString(), target.toString())
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                error("Synthetic junction preparation timed out")
            }
            check(process.exitValue() == 0) { "Synthetic junction preparation failed" }
        } else {
            Files.createSymbolicLink(alias, target)
        }
        try {
            assertEquals(OwnerQueryPreparationException.Stage.INPUT, assertFailsWith<OwnerQueryPreparationException> {
                OwnerQueryPreparation.prepare(alias.resolve("snapshot.json"), primary, member, clock, Duration.ofSeconds(10)).use { }
            }.stage)
        } finally {
            Files.delete(alias)
        }
        assertTrue(Files.exists(path))
        if (!windows) {
            val fileAlias = directory.resolve("file-alias.json")
            Files.createSymbolicLink(fileAlias, path)
            try {
                assertEquals(OwnerQueryPreparationException.Stage.INPUT, assertFailsWith<OwnerQueryPreparationException> {
                    OwnerQueryPreparation.prepare(fileAlias, primary, member, clock, Duration.ofSeconds(10)).use { }
                }.stage)
            } finally {
                Files.delete(fileAlias)
            }
        }
    }
}
