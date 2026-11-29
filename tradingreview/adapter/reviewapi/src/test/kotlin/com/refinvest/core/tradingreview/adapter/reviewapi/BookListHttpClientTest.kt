package com.refinvest.core.tradingreview.adapter.reviewapi

import com.refinvest.core.tradingreview.port.common.ownerquery.BookListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.outbound.ownerquery.BookListReader
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import com.sun.net.httpserver.HttpExchange
import java.nio.file.Path
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.io.TempDir
import org.springframework.transaction.support.TransactionSynchronizationManager

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookListHttpClientTest {
    private lateinit var fixture: TlsFixture
    private val handler = AtomicReference<(HttpExchange) -> Unit>({ error("no test handler") })
    private val trace = "12345678901234567890123456789012"
    private val query = BookListReader.Request(9223372036854775806,0,1,"00-$trace-1234567890123456-01","vendor=value")
    private val token = OwnerQueryDelegation("header.claims.signature",Instant.now().plusSeconds(60))
    private val item = """{"id":"9007199254740993","tradingAccountId":"9223372036854775806","venue":"BINANCE","productFamily":"LINEAR_PERPETUAL","positionMode":"ONE_WAY","settlementAsset":"USDT","reviewTimezone":"계정","status":"ACTIVE","createdAt":"2026-11-28T00:00:00Z"}"""
    private val body = """{"items":[$item],"page":0,"size":1,"total":1}"""

    @BeforeAll fun prepare(@TempDir directory:Path) {fixture=TlsFixture(TlsFixture.identity(directory)){handler.get()(it)}}
    @AfterAll fun close() {if(::fixture.isInitialized)fixture.close()}

    private fun client(max:Int=2)=BookListHttpClient(OwnerMetadataHttpOptions(fixture.origin,{"A".repeat(43)},
        Duration.ofSeconds(1),Duration.ofSeconds(2),max,listOf(fixture.certificate)))
    private fun reply(exchange:HttpExchange,status:Int=200,value:ByteArray=body.toByteArray(),chunked:Boolean=false){
        exchange.responseHeaders.add("Content-Type","application/json")
        exchange.responseHeaders.add("Cache-Control","no-store")
        exchange.sendResponseHeaders(status,if(chunked)0 else value.size.toLong())
        exchange.responseBody.write(value)
    }
    private fun result(call:BookListCall)=call.result.toCompletableFuture().get(5,TimeUnit.SECONDS)
    private fun failure(call:BookListCall)=assertIs<BookListResult.Failure>(result(call)).kind

    @Test fun `TLS rebuilds canonical paging credentials and trace without forwarding identity headers`() {
        handler.set {exchange ->
            assertEquals("/internal/trading-review/v1/accounts/9223372036854775806/books?page=0&size=1",exchange.requestURI.toString())
            assertEquals("Bearer ${"A".repeat(43)}",exchange.requestHeaders.getFirst("Authorization"))
            assertEquals(token.compactToken,exchange.requestHeaders.getFirst("X-RefInvest-User-Delegation"))
            assertTrue(exchange.requestHeaders.getFirst("traceparent").startsWith("00-$trace-"))
            assertNull(exchange.requestHeaders.getFirst("Cookie"))
            assertNull(exchange.requestHeaders.getFirst("X-Owner-ID"))
            assertNull(exchange.requestHeaders.getFirst("Baggage"))
            reply(exchange)
        }
        client().use {transport ->assertEquals("9007199254740993",assertIs<BookListResult.Page>(result(transport.read(query,token,Duration.ofSeconds(3)))).items.single().id)}
    }

    @Test fun `large valid page succeeds while declared and streamed cap plus one fail and release slot`() {
        val selected=AtomicInteger(0)
        val page="""{"items":[${(100 downTo 1).joinToString(","){item.replace("9007199254740993",it.toString()).replace("계정","x".repeat(16000))}}],"page":0,"size":100,"total":100}""".toByteArray()
        handler.set {exchange ->when(selected.get()){
            0->reply(exchange,value=page)
            1->reply(exchange,value=ByteArray((2 shl 20)+1){32})
            2->reply(exchange,value=ByteArray((2 shl 20)+1){32},chunked=true)
            else->reply(exchange)
        }}
        client(1).use {transport ->
            assertEquals(100,assertIs<BookListResult.Page>(result(transport.read(query.copy(size=100),token,Duration.ofSeconds(3)))).items.size)
            for(mode in 1..2){
                selected.set(mode)
                assertEquals(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR,failure(transport.read(query,token,Duration.ofSeconds(3))))
            }
            selected.set(3)
            assertIs<BookListResult.Page>(result(transport.read(query,token,Duration.ofSeconds(3))))
        }
    }

    @Test fun `Book parent errors are preserved while internal authentication and challenges remain hidden`() {
        val selected=AtomicReference(200 to "")
        handler.set {exchange ->
            val(status,code)=selected.get()
            val(message,retry)=when(status){400->"Invalid request" to false;403->"Access denied" to false;404->"Resource not found" to false;410->"Resource deleted" to false;else->"Service unavailable" to true}
            reply(exchange,status,"""{"code":"$code","message":"$message","traceId":"$trace","retryable":$retry}""".toByteArray())
        }
        client().use {transport ->for((status,code,want)in listOf(
            Triple(401,"USER_DELEGATION_INVALID",OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR),
            Triple(403,"CALLER_NOT_ALLOWED",OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR),
            Triple(403,"MEMBER_ACCESS_DENIED",OwnerMetadataFailure.MEMBER_ACCESS_DENIED),
            Triple(404,"RESOURCE_NOT_FOUND",OwnerMetadataFailure.RESOURCE_NOT_FOUND),
            Triple(410,"RESOURCE_DELETED",OwnerMetadataFailure.RESOURCE_DELETED),
            Triple(503,"AUTHORITY_UNAVAILABLE",OwnerMetadataFailure.AUTHORITY_UNAVAILABLE),
            Triple(503,"unregistered",OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR),
        )){
            selected.set(status to code)
            assertEquals(want,failure(transport.read(query,token,Duration.ofSeconds(3))))
        }}
    }

    @Test fun `pending body deadline cancellation and shutdown reuse bounded slots`() {
        val arrived=AtomicReference(CountDownLatch(1))
        val release=AtomicReference(CountDownLatch(1))
        handler.set {exchange ->
            exchange.responseHeaders.add("Content-Type","application/json")
            exchange.responseHeaders.add("Cache-Control","no-store")
            exchange.sendResponseHeaders(200,body.toByteArray().size.toLong())
            exchange.responseBody.write('{'.code);exchange.responseBody.flush()
            arrived.get().countDown()
            release.get().await(3,TimeUnit.SECONDS)
        }
        client(1).use {transport ->
            val pending=transport.read(query,token,Duration.ofSeconds(2))
            assertTrue(arrived.get().await(2,TimeUnit.SECONDS))
            assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,failure(transport.read(query,token,Duration.ofSeconds(1))))
            pending.cancel()
            assertTrue(pending.result.toCompletableFuture().isCancelled)
            release.get().countDown()
            handler.set {reply(it)}
            assertIs<BookListResult.Page>(result(transport.read(query,token,Duration.ofSeconds(3))))
        }
        arrived.set(CountDownLatch(1));release.set(CountDownLatch(1))
        handler.set {exchange ->arrived.get().countDown();release.get().await(2,TimeUnit.SECONDS);reply(exchange)}
        client(1).use {transport ->
            val pending=transport.read(query,token,Duration.ofMillis(100))
            assertEquals(OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED,failure(pending))
            release.get().countDown()
        }
    }

    @Test fun `active transaction and invalid paging perform no network I O`() {
        val calls=AtomicInteger()
        handler.set {calls.incrementAndGet();reply(it)}
        client().use {transport ->
            assertEquals(OwnerMetadataFailure.INVALID_REQUEST,failure(transport.read(query.copy(size=0),token,Duration.ofSeconds(1))))
            TransactionSynchronizationManager.setActualTransactionActive(true)
            try {assertEquals(OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE,failure(transport.read(query,token,Duration.ofSeconds(1))))}
            finally {TransactionSynchronizationManager.setActualTransactionActive(false)}
            assertEquals(0,calls.get())
        }
    }
}
