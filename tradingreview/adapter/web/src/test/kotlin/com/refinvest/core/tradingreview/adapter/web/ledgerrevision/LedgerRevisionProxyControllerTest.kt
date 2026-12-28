package com.refinvest.core.tradingreview.adapter.web.ledgerrevision

import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayCall
import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.LedgerRevisionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get.ProxyLedgerRevisionGetUseCase
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.LedgerRevisionListProxyQuery
import com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list.ProxyLedgerRevisionListUseCase
import java.net.URI
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.HttpMethod
import org.springframework.mock.env.MockEnvironment
import org.springframework.mock.web.MockFilterChain
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper

class LedgerRevisionProxyControllerTest {
    private val gets = mutableListOf<LedgerRevisionGetProxyQuery>()
    private val lists = mutableListOf<LedgerRevisionListProxyQuery>()
    private var reply: LedgerRevisionRelayResult = LedgerRevisionRelayResult.Relay(200, """{ "id": "x" }""".toByteArray())
    private val get = ProxyLedgerRevisionGetUseCase {
        gets.add(it)
        LedgerRevisionRelayCall(CompletableFuture.completedFuture(reply), Duration.ofSeconds(5)) {}
    }
    private val list = ProxyLedgerRevisionListUseCase {
        lists.add(it)
        StagedRelayCall.failed(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
    }
    private val mvc = MockMvcBuilders.standaloneSetup(
        LedgerRevisionGetProxyController(get), LedgerRevisionListProxyController(list, JsonMapper.builder().build()),
    ).build()
    private val single = "/ledger-revisions/$ID"
    private val page = "/trading-books/31/ledger-revisions"

    @Test
    fun `the single read answers the original bytes and names every failure`() {
        val done = perform(at(single).header("traceparent", "00-${"1".repeat(32)}-${"2".repeat(16)}-01"))
        assertEquals(200, done.status)
        assertEquals("no-store", done.getHeader("Cache-Control"))
        assertEquals("application/json", done.contentType)
        assertContentEquals((reply as LedgerRevisionRelayResult.Relay).body, done.contentAsByteArray)
        assertEquals(ID, gets.single().ledgerRevisionId)
        assertTrue(gets.single().traceParent!!.startsWith("00-${"1".repeat(32)}-"))

        for ((kind, expected) in mapOf(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to (502 to "UPSTREAM_SERVICE_ERROR"),
            OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE to (503 to "TRADING_REVIEW_UNAVAILABLE"),
            OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to (504 to "REQUEST_DEADLINE_EXCEEDED"))) {
            reply = LedgerRevisionRelayResult.Failure(kind)
            val failed = perform(at(single))
            assertEquals(expected.first, failed.status)
            assertEquals("no-store", failed.getHeader("Cache-Control"))
            assertTrue(expected.second in failed.contentAsString && "\"retryable\":true" in failed.contentAsString)
        }
    }

    @Test
    fun `a Revision ID has one spelling`() {
        for (id in listOf(ID.uppercase(), ID.replace("-", ""), "{$ID}".replace("{", "%7B").replace("}", "%7D"), "51", ID.dropLast(1), ID + "0",
            ID.replaceFirst("3", "%33"), ID.replaceFirst("a", "g"))) refused(at("/ledger-revisions/$id"))
        assertTrue(gets.isEmpty())
    }

    @Test
    fun `a single read takes no query and neither read takes a body`() {
        refused(at("$single?"))
        refused(at("$single?x=1"))
        for (path in listOf(single, page)) {
            refused(at(path).content("{}"))
            refused(at(path).header("Transfer-Encoding", "chunked"))
            refused(at(path).header("X-Large", "x".repeat(16_384)))
        }
        assertTrue(gets.isEmpty() && lists.isEmpty())
    }

    @Test
    fun `the list takes a canonical Book and one page and size`() {
        for ((query, expected) in listOf("" to (0 to 20), "?page=0&size=1" to (0 to 1), "?size=100&page=2147483647" to (Int.MAX_VALUE to 100),
            "?p%61ge=3" to (3 to 20))) {
            assertEquals(502, perform(at(page + query)).status)
            assertEquals(31L, lists.last().bookId)
            assertEquals(expected, lists.last().run { this.page to size }, query)
        }
        val sent = lists.size
        for (query in listOf("?", "?page", "?page=", "?page=1&page=1", "?page=01", "?page=-1", "?page=2147483648", "?size=0", "?size=101",
            "?sort=x", "?page=1&", "?Page=1")) refused(at(page + query))
        for (id in listOf("0", "-1", "+1", "01", "abc", "9223372036854775808", "%31")) refused(at("/trading-books/$id/ledger-revisions"))
        assertEquals(sent, lists.size)
        perform(at("/trading-books/${Long.MAX_VALUE}/ledger-revisions"))
        assertEquals(Long.MAX_VALUE, lists.last().bookId)
    }

    @Test
    fun `only GET of the two routes is served and marked by the filter`() {
        for (path in listOf(single, page)) {
            assertEquals(404, mvc.perform(request(HttpMethod.HEAD, URI(path))).andReturn().response.status)
            assertEquals(405, mvc.perform(request(HttpMethod.POST, URI(path))).andReturn().response.status)
        }
        assertTrue(gets.isEmpty() && lists.isEmpty())

        for (route in LedgerRevisionProxyRoute.entries) {
            val filter = LedgerRevisionProxyHeadersFilter(MockEnvironment().withProperty("trading-review.${route.flag}.enabled", "true"))
            fun marked(method: String, path: String): Boolean {
                val response = MockHttpServletResponse()
                filter.doFilter(MockHttpServletRequest(method, path), response, MockFilterChain())
                return response.getHeader("Cache-Control") == "no-store"
            }
            assertEquals(route == LedgerRevisionProxyRoute.GET, marked("GET", single))
            assertEquals(route == LedgerRevisionProxyRoute.LIST, marked("GET", page))
            for (path in listOf(single, page)) assertEquals(false, marked("POST", path))
            assertEquals(false, marked("GET", "$single/analyses"))
        }
    }

    private fun at(path: String): MockHttpServletRequestBuilder = request(HttpMethod.GET, URI(path))

    private fun perform(builder: MockHttpServletRequestBuilder): MockHttpServletResponse {
        val result = mvc.perform(builder).andReturn()
        if (!result.request.isAsyncStarted) return result.response
        // The list writes its own response and completes; the single read is dispatched again.
        val context = result.request.asyncContext as org.springframework.mock.web.MockAsyncContext
        if (URI(result.request.requestURI).path.startsWith("/trading-books/")) {
            val done = CompletableFuture<Unit>()
            context.addListener(object : jakarta.servlet.AsyncListener {
                override fun onComplete(event: jakarta.servlet.AsyncEvent) { done.complete(Unit) }
                override fun onTimeout(event: jakarta.servlet.AsyncEvent) = Unit
                override fun onError(event: jakarta.servlet.AsyncEvent) = Unit
                override fun onStartAsync(event: jakarta.servlet.AsyncEvent) = Unit
            })
            if (result.request.isAsyncStarted) done.get(10, TimeUnit.SECONDS)
            return result.response
        }
        return mvc.perform(asyncDispatch(result)).andReturn().response
    }

    private fun refused(builder: MockHttpServletRequestBuilder) {
        val response = perform(builder)
        assertEquals(400, response.status)
        assertEquals("no-store", response.getHeader("Cache-Control"))
        assertTrue("REQUEST_INVALID" in response.contentAsString)
    }

    private companion object {
        const val ID = "3f2a9c10-5b7e-4d21-9a44-0c1d2e3f4a5b"
    }
}
