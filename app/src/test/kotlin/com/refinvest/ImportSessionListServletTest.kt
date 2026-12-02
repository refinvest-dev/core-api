package com.refinvest

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionListProxyController
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ImportSessionListProxyQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ProxyImportSessionListUseCase
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Supplier
import org.apache.catalina.startup.Tomcat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.AnnotatedBeanDefinitionReader
import org.springframework.core.env.MapPropertySource
import org.springframework.web.context.support.GenericWebApplicationContext
import org.springframework.web.servlet.DispatcherServlet
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ImportSessionListServletTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `Spring route preserves verified status bytes and canonicalizes only valid queries`() {
        val checks = AtomicInteger()
        val query = AtomicReference<ImportSessionListProxyQuery>()
        val expected = """{ "total": 0, "items": [], "page": 2147483647, "size": 100 }""".encodeToByteArray()
        val useCase = ProxyImportSessionListUseCase {
            checks.incrementAndGet()
            query.set(it)
            ImportSessionListCall(Duration.ofSeconds(5), { sink ->
                sink.begin(200, expected.size.toLong()).use { output -> output.write(expected) }
                null
            }, {})
        }

        container(useCase) { origin ->
            HttpClient.newHttpClient().use { client ->
                val response = get(client, origin, "$route?%73ize=100&page=2147483647")
                assertEquals(200, response.statusCode())
                assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow())
                assertEquals(expected.size.toLong(), response.headers().firstValueAsLong("Content-Length").orElseThrow())
                assertContentEquals(expected, response.body())
                val actual = query.get()
                assertEquals(42L, actual.bookId)
                assertEquals(Int.MAX_VALUE, actual.page)
                assertEquals(100, actual.size)

                // JDK HttpClient omits an empty query marker. Send it verbatim for this boundary.
                importSessionListTestSocket(origin, "$route?", connectionClose = true).use { socket ->
                    assertTrue(socket.inputStream.bufferedReader().readLine().startsWith("HTTP/1.1 400"))
                }
                for (path in listOf("$route?size=", "$route?page=0&%70age=1", "$route?page=01",
                    "$route?size=101", "$route?other=1", "$route?size=%ff", "/trading-books/%34%32/imports")) {
                    val invalid = get(client, origin, path)
                    assertEquals(400, invalid.statusCode(), path)
                    val body = mapper.readTree(invalid.body())
                    assertEquals("REQUEST_INVALID", body["code"].asString())
                    assertEquals(traceId, body["traceId"].asString())
                }
                assertEquals(1, checks.get())
            }
        }
    }

    @Test
    fun `precommit failures return one public error envelope`() {
        val failure = AtomicReference(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        container(ProxyImportSessionListUseCase { ImportSessionListCall.failed(failure.get()) }) { origin ->
            HttpClient.newHttpClient().use { client ->
                for ((kind, expected) in listOf(
                    OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to (502 to "UPSTREAM_SERVICE_ERROR"),
                    OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE to (503 to "TRADING_REVIEW_UNAVAILABLE"),
                    OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to (504 to "REQUEST_DEADLINE_EXCEEDED"),
                )) {
                    failure.set(kind)
                    val response = get(client, origin, route)
                    assertEquals(expected.first, response.statusCode())
                    val body = mapper.readTree(response.body())
                    assertEquals(expected.second, body["code"].asString())
                    assertEquals(traceId, body["traceId"].asString())
                    assertTrue(body["retryable"].asBoolean())
                }
            }
        }
    }

    @Test
    fun `socket reset stops downstream streaming and completes the call`() {
        val began = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val transferred = AtomicInteger()
        val chunk = ByteArray(64 shl 10) { 'a'.code.toByte() }
        val chunks = 1024
        val call = ImportSessionListCall(Duration.ofSeconds(12), { sink ->
            sink.begin(200, chunk.size.toLong() * chunks).use { output ->
                repeat(chunks) {
                    output.write(chunk)
                    transferred.incrementAndGet()
                    began.countDown()
                }
            }
            null
        }, cancelled::countDown)

        container(ProxyImportSessionListUseCase { call }) { origin ->
            importSessionListTestSocket(origin, route).use {
                assertTrue(began.await(5, SECONDS))
                assertTrue(transferred.get() < chunks, "test response must exceed the socket buffers")
            }
            assertTrue(cancelled.await(5, SECONDS))
            call.completion.toCompletableFuture().get(5, SECONDS)
            assertTrue(transferred.get() < chunks)
        }
    }

    @Test
    fun `a stalled downstream is bounded even when the client leaves its socket open`() {
        val began = CountDownLatch(1)
        val chunk = ByteArray(64 shl 10)
        val chunks = 1024
        val transferred = AtomicInteger()
        val call = ImportSessionListCall(Duration.ofSeconds(2), { sink ->
            sink.begin(200, chunk.size.toLong() * chunks).use { output ->
                repeat(chunks) {
                    output.write(chunk)
                    transferred.incrementAndGet()
                    began.countDown()
                }
            }
            null
        }, {})
        container(ProxyImportSessionListUseCase { call }) { origin ->
            importSessionListTestSocket(origin, route).use {
                assertTrue(began.await(5, SECONDS))
                call.completion.toCompletableFuture().get(6, SECONDS)
                assertTrue(transferred.get() < chunks)
            }
        }
    }

    private fun container(useCase: ProxyImportSessionListUseCase, verify: (URI) -> Unit) =
        withImportSessionListServlet(directory, useCase, verify)

    private fun get(client: HttpClient, origin: URI, path: String): HttpResponse<ByteArray> =
        client.send(HttpRequest.newBuilder(URI("$origin$path")).timeout(Duration.ofSeconds(6))
            .header("traceparent", traceParent).GET().build(), HttpResponse.BodyHandlers.ofByteArray())

    @TestConfiguration(proxyBeanMethods = false)
    @EnableWebMvc
    class Mvc

    private companion object {
        const val route = "/trading-books/42/imports"
        const val traceId = "12345678901234567890123456789012"
        const val traceParent = "00-$traceId-1234567890123456-01"
        val mapper = JsonMapper.builder().build()
    }
}

internal fun withImportSessionListServlet(directory: Path, useCase: ProxyImportSessionListUseCase, verify: (URI) -> Unit) {
    val tomcat = Tomcat().apply {
        setBaseDir(directory.toString())
        setPort(0)
        connector.setProperty("address", "127.0.0.1")
        connector.setProperty("socket.txBufSize", "8192")
    }
    val web = GenericWebApplicationContext()
    web.environment.propertySources.addFirst(MapPropertySource("fixture",
        mapOf("trading-review.import-session-list-proxy.enabled" to "true")))
    web.registerBean(ProxyImportSessionListUseCase::class.java, Supplier { useCase })
    web.registerBean(ObjectMapper::class.java, Supplier { JsonMapper.builder().build() })
    AnnotatedBeanDefinitionReader(web).register(ImportSessionListServletTest.Mvc::class.java, ImportSessionListProxyController::class.java)
    try {
        val context = tomcat.addContext("", directory.toString())
        Tomcat.addServlet(context, "mvc", DispatcherServlet(web)).apply {
            isAsyncSupported = true
            loadOnStartup = 1
        }
        context.addServletMappingDecoded("/", "mvc")
        tomcat.start()
        verify(URI("http://127.0.0.1:${tomcat.connector.localPort}"))
    } finally {
        tomcat.stop()
        tomcat.destroy()
        web.close()
    }
}

internal fun importSessionListTestSocket(origin: URI, path: String, connectionClose: Boolean = false) = Socket().apply {
    receiveBufferSize = 4096
    soTimeout = 6000
    if (!connectionClose) setSoLinger(true, 0)
    connect(InetSocketAddress(origin.host, origin.port), 3000)
    val close = if (connectionClose) "Connection: close\r\n" else ""
    getOutputStream().write("GET $path HTTP/1.1\r\nHost: ${origin.host}:${origin.port}\r\n$close\r\n".encodeToByteArray())
}
