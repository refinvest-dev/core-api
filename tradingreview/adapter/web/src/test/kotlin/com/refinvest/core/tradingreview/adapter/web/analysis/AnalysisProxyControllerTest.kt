package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisOperation
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayResult
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.AnalysisProxyCommand
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import java.net.URI
import java.time.Duration
import java.util.concurrent.CompletableFuture
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import org.springframework.http.HttpMethod
import org.springframework.mock.web.MockAsyncContext
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class AnalysisProxyControllerTest {
    private val calls = mutableListOf<AnalysisProxyCommand>()
    private var reply: AnalysisRelayResult = AnalysisRelayResult.Relay(200, """{ "id": "71" }""".toByteArray())
    private var relay: (AnalysisProxyCommand) -> AnalysisRelayCall = { AnalysisRelayCall.completed(reply) }
    private val proxy = ProxyAnalysisUseCase {
        calls.add(it)
        relay(it)
    }
    private val mvc = MockMvcBuilders.standaloneSetup(
        AnalysisAdmitProxyController(proxy), AnalysisRunReadProxyController(proxy), AnalysisRunsListProxyController(proxy),
        AnalysisReviewReadProxyController(proxy), AnalysisMetricReadProxyController(proxy), AnalysisMetricPairsListProxyController(proxy),
        AnalysisReviewUnitsListProxyController(proxy), AnalysisReviewUnitReadProxyController(proxy),
        AnalysisReviewUnitEvidenceReadProxyController(proxy),
    ).build()

    private val single = mapOf(
        AnalysisOperation.RUN_READ to "/trading-analysis-runs/71",
        AnalysisOperation.REVIEW_READ to "/trading-analysis-runs/71/review",
        AnalysisOperation.METRIC_READ to "/trading-analysis-runs/71/metrics/ENTRY",
        AnalysisOperation.REVIEW_UNIT_READ to "/trading-analysis-runs/71/review-units/unit_1",
    )
    private val lists = mapOf(
        AnalysisOperation.RUNS_LIST to "/trading-books/31/analysis-runs",
        AnalysisOperation.METRIC_PAIRS_LIST to "/trading-analysis-runs/71/metrics/EXPOSURE/pairs",
        AnalysisOperation.REVIEW_UNITS_LIST to "/trading-analysis-runs/71/review-units",
        AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ to "/trading-analysis-runs/71/review-units/unit_1/evidence",
    )
    private val analyses = "/ledger-revisions/51/analyses"

    @Test
    fun `each route relays its own operation and answers the original bytes with no-store`() {
        for ((operation, path) in single + lists) {
            val done = perform(get(path).header("traceparent", "00-${"1".repeat(32)}-${"2".repeat(16)}-01"))
            assertEquals(200, done.response.status, path)
            assertEquals("no-store", done.response.getHeader("Cache-Control"))
            assertEquals("application/json", done.response.contentType)
            assertContentEquals((reply as AnalysisRelayResult.Relay).body, done.response.contentAsByteArray)
            val command = calls.last()
            assertEquals(operation, command.request.operation)
            assertTrue(command.traceParent!!.startsWith("00-${"1".repeat(32)}-"))
        }
        assertEquals(single.size + lists.size, calls.size)

        reply = AnalysisRelayResult.Relay(202, """{ "id": "72" }""".toByteArray())
        val done = perform(post("""{"analysisConfig":{}}"""))
        assertEquals(202, done.response.status)
        assertEquals("""{ "id": "72" }""", done.response.contentAsString)
        val admit = assertIs<AnalysisRequest.Admit>(calls.last().request)
        assertEquals("51", admit.ledgerRevisionId)
        assertEquals("Mixed.Key~1", admit.idempotencyKey)
    }

    @Test
    fun `IDs are handed on as they were written and Go decides whether they exist`() {
        for (id in listOf("71", "071", "0", "-1", "+7", "9223372036854775808", "abc", "a:b@c", "7=1&x", "~")) {
            perform(get("/trading-analysis-runs/$id"))
            assertEquals(id, assertIs<AnalysisRequest.RunRead>(calls.last().request).analysisRunId)
            perform(get("/trading-analysis-runs/$id/metrics/$id"))
            assertEquals(id, assertIs<AnalysisRequest.MetricRead>(calls.last().request).metricId)
        }
        for (path in listOf("/trading-analysis-runs/%37%31", "/trading-analysis-runs/7%201", "/trading-analysis-runs/71/metrics/%45NTRY",
            "/trading-analysis-runs/%EA%B0%80/review")) refused(get(path))

        // Only the opaque unit ID may be escaped. A plus sign in a path is a plus sign.
        for ((written, id) in listOf("a%20b" to "a b", "a+b" to "a+b", "%EB%8B%A8%EC%9C%84" to "단위", "a:b" to "a:b")) {
            perform(get("/trading-analysis-runs/71/review-units/$written"))
            assertEquals(id, assertIs<AnalysisRequest.ReviewUnitRead>(calls.last().request).reviewUnitId)
            perform(get("/trading-analysis-runs/71/review-units/$written/evidence"))
            assertEquals(id, assertIs<AnalysisRequest.ReviewUnitEvidenceRead>(calls.last().request).reviewUnitId)
        }
        for (written in listOf("%ff", "%00", "%2e%2e")) {
            refused(get("/trading-analysis-runs/71/review-units/$written"))
            refused(get("/trading-analysis-runs/71/review-units/$written/evidence"))
        }
    }

    @Test
    fun `a Book ID is a canonical positive int64`() {
        perform(get("/trading-books/${Long.MAX_VALUE}/analysis-runs"))
        assertEquals(Long.MAX_VALUE, assertIs<AnalysisRequest.RunsList>(calls.last().request).tradingBookId)
        for (id in listOf("0", "-1", "+1", "01", "1.0", "abc", "9223372036854775808", "%31")) refused(get("/trading-books/$id/analysis-runs"))
    }

    @Test
    fun `single reads take no query and no read takes a body`() {
        for (path in single.values) {
            refused(get("$path?"))
            refused(get("$path?x=1"))
        }
        for (path in single.values + lists.values) {
            refused(get(path).content("{}"))
            refused(get(path).header("Transfer-Encoding", "chunked"))
            refused(get(path).header("Content-Encoding", "gzip"))
            refused(get(path).header("X-Large", "x".repeat(16_384)))
        }
    }

    @Test
    fun `lists take one canonical page and size and only their own filters`() {
        for (path in lists.values) {
            for ((query, expected) in listOf("" to (0 to 20), "?page=0&size=1" to (0 to 1), "?size=100&page=2147483647" to (Int.MAX_VALUE to 100),
                "?page=3" to (3 to 20), "?p%61ge=3" to (3 to 20))) {
                perform(get(path + query))
                assertEquals(expected, page(calls.last().request), path + query)
            }
            for (query in listOf("?", "?page", "?page=", "?=1", "?page=1&page=1", "?page=01", "?page=-1", "?page=+1", "?page=2147483648", "?size=0",
                "?size=101", "?sort=x", "?page=1&", "?Page=1", "?page=1.0")) refused(get(path + query))
            // java.net.URI cannot hold a broken escape.
            refused(get(path).with { it.apply { queryString = "page=%zz" } })
        }
        for (key in listOf("metricId", "membershipRole")) {
            refused(get("${lists[AnalysisOperation.RUNS_LIST]}?$key=X"))
            refused(get("${lists[AnalysisOperation.METRIC_PAIRS_LIST]}?$key=X"))
            refused(get("${lists[AnalysisOperation.REVIEW_UNIT_EVIDENCE_READ]}?$key=X"))
        }

        val units = lists.getValue(AnalysisOperation.REVIEW_UNITS_LIST)
        for ((query, expected) in listOf("" to (null to null), "?metricId=A" to ("A" to null), "?membershipRole=B" to (null to "B"),
            "?membershipRole=B&size=5&metricId=A" to ("A" to "B"))) {
            perform(get(units + query))
            val sent = assertIs<AnalysisRequest.ReviewUnitsList>(calls.last().request)
            assertEquals(expected, sent.metricId to sent.membershipRole)
        }
        for (query in listOf("?metricId=", "?metricId=A&metricId=A", "?metricId=a%26size%3D1", "?membershipRole=x", "?metricId=A%20")) refused(get(units + query))
    }

    @Test
    fun `an admission body is checked for its shape and relayed byte for byte`() {
        val bodies = listOf("""{"analysisConfig":{}}""", """ { "publishAsLatest" : false, "analysisConfig":{"x":[1.50]}, "analyticsVersionSet":null } """,
            """{"analyticsVersionSet":{"versionSetHash":"a"},"analysisConfig":{"analysisPeriod":{}},"publishAsLatest":true}""", atLimit(16 * 1024))
        for (body in bodies) {
            assertEquals(200, perform(post(body)).response.status)
            assertContentEquals(body.toByteArray(), assertIs<AnalysisRequest.Admit>(calls.last().request).body)
        }
        perform(post(bodies[0]).contentType("application/json; charset=UTF-8"))
        assertEquals(bodies.size + 1, calls.size)

        for (body in listOf("", "null", "[]", "{}", "{", """{"analysisConfig":null}""", """{"analysisConfig":[]}""", """{"analysisConfig":{}} {}""",
            """{"analysisConfig":{},"analysisConfig":{}}""", """{"analysisConfig":{"a":1,"a":2}}""", """{"analysisConfig":{},"other":1}""",
            """{"analysisConfig":{},"publishAsLatest":null}""", """{"analysisConfig":{},"publishAsLatest":"true"}""",
            """{"analysisConfig":{},"analyticsVersionSet":[]}""", """{"AnalysisConfig":{}}""", atLimit(16 * 1024 + 1))) refused(post(body))
        refused(post(bodies[0]).contentType("text/plain"))
        refused(post(bodies[0]).contentType("application/json; charset=ISO-8859-1"))
        refused(post(bodies[0]).header("Content-Encoding", "gzip"))
        refused(post(bodies[0]).content("""{"analysisConfig":{"a":"é"}}""".toByteArray(Charsets.ISO_8859_1)))
        refused(post(bodies[0], "$analyses?x=1"))
        refused(post(bodies[0], "/ledger-revisions/%35/analyses"))
    }

    @Test
    fun `an admission needs one well formed idempotency key`() {
        for (keys in listOf(emptyList(), listOf("a", "b"), listOf(""), listOf("a b"), listOf("a".repeat(129)))) {
            val builder = request(HttpMethod.POST, URI(analyses)).contentType("application/json").content("""{"analysisConfig":{}}""")
            keys.forEach { builder.header("Idempotency-Key", it) }
            refused(builder, "IDEMPOTENCY_KEY_INVALID")
        }
        val longest = "a".repeat(128)
        perform(post("""{"analysisConfig":{}}""", key = longest))
        assertEquals(longest, assertIs<AnalysisRequest.Admit>(calls.last().request).idempotencyKey)
    }

    @Test
    fun `a HEAD request is not a read`() {
        for (path in single.values + lists.values) {
            val response = perform(request(HttpMethod.HEAD, URI(path))).response
            assertEquals(404, response.status)
            assertEquals("no-store", response.getHeader("Cache-Control"))
        }
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `failures have one public form and registered errors keep their bytes`() {
        for ((kind, expected) in mapOf(
            OwnerMetadataFailure.INVALID_REQUEST to (400 to "REQUEST_INVALID"),
            OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE to (503 to "TRADING_REVIEW_UNAVAILABLE"),
            OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to (504 to "REQUEST_DEADLINE_EXCEEDED"),
            OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to (502 to "UPSTREAM_SERVICE_ERROR"),
        )) {
            reply = AnalysisRelayResult.Failure(kind)
            val response = perform(get("/trading-analysis-runs/71")).response
            assertEquals(expected.first, response.status)
            assertEquals("no-store", response.getHeader("Cache-Control"))
            val body = response.getContentAsString(Charsets.UTF_8)
            assertTrue(Regex("""\{"code":"${expected.second}","message":"요청을 처리할 수 없습니다\.","traceId":"[0-9a-f]{32}","retryable":${expected.first >= 502}}""")
                .matches(body), body)
        }
        val conflict = """{ "code":"RESULT_NOT_AVAILABLE" }""".toByteArray()
        reply = AnalysisRelayResult.Relay(409, conflict)
        val response = perform(get("/trading-analysis-runs/71/review")).response
        assertEquals(409, response.status)
        assertContentEquals(conflict, response.contentAsByteArray)
    }

    @Test
    fun `an expired budget answers 504 and cancels the exchange`() {
        var cancelled = 0
        relay = { AnalysisRelayCall(CompletableFuture(), Duration.ofSeconds(1)) { cancelled++ } }
        val pending = mvc.perform(get("/trading-analysis-runs/71")).andReturn()
        val context = pending.request.asyncContext as MockAsyncContext
        assertEquals(1_000, context.timeout)
        context.listeners.forEach { it.onTimeout(jakarta.servlet.AsyncEvent(context)) }
        val done = mvc.perform(asyncDispatch(pending)).andReturn().response
        assertEquals(504, done.status)
        assertTrue(cancelled > 0)
    }

    @Test
    fun `a route belongs to one operation and only a true setting selects it`() {
        val paths = single + lists + (AnalysisOperation.ADMIT to analyses)
        assertEquals(AnalysisOperation.entries, AnalysisProxyRoute.entries.map { it.operation })
        assertEquals(AnalysisProxyRoute.entries.size, AnalysisProxyRoute.entries.map { it.flag }.toSet().size)
        for ((operation, path) in paths) {
            val method = if (operation == AnalysisOperation.ADMIT) "POST" else "GET"
            val request = request(HttpMethod.valueOf(method), URI(path)).buildRequest(org.springframework.mock.web.MockServletContext())
            assertEquals(listOf(operation), AnalysisProxyRoute.entries.filter { it.matches(request) }.map { it.operation }, path)
            request.method = "DELETE"
            assertTrue(AnalysisProxyRoute.entries.none { it.matches(request) })
        }
        for (route in AnalysisProxyRoute.entries) {
            for ((value, selected) in listOf(null to false, "false" to false, "yes" to false, "true" to true)) {
                val environment = MockEnvironment()
                if (value != null) environment.setProperty("trading-review.${route.flag}.enabled", value)
                assertEquals(if (selected) listOf(route) else emptyList(), AnalysisProxyRoute.entries.filter { it.isSelected(environment) })
            }
        }
    }

    @Test
    fun `the filter marks only the selected routes`() {
        val environment = MockEnvironment().withProperty("trading-review.analysis-run-read-proxy.enabled", "true")
        val filter = AnalysisProxyHeadersFilter(environment)
        for ((operation, path) in single + lists) {
            val request = org.springframework.mock.web.MockHttpServletRequest("GET", path)
            val response = org.springframework.mock.web.MockHttpServletResponse()
            filter.doFilter(request, response, org.springframework.mock.web.MockFilterChain())
            if (operation == AnalysisOperation.RUN_READ) {
                assertEquals("no-store", response.getHeader("Cache-Control"))
                assertTrue(Regex("[0-9a-f]{32}").matches(request.getAttribute("com.refinvest.http.error-trace-id") as String))
            } else {
                assertNull(response.getHeader("Cache-Control"), path)
            }
        }
    }

    private fun get(path: String): MockHttpServletRequestBuilder = request(HttpMethod.GET, URI(path))

    private fun post(body: String, path: String = analyses, key: String = "Mixed.Key~1"): MockHttpServletRequestBuilder =
        request(HttpMethod.POST, URI(path)).contentType("application/json").header("Idempotency-Key", key).content(body.toByteArray())

    private fun perform(builder: MockHttpServletRequestBuilder): MvcResult {
        val result = mvc.perform(builder).andReturn()
        return if (result.request.isAsyncStarted) mvc.perform(asyncDispatch(result)).andReturn() else result
    }

    private fun refused(builder: MockHttpServletRequestBuilder, code: String = "REQUEST_INVALID") {
        val before = calls.size
        val done = perform(builder)
        val name = "${done.request.requestURI}?${done.request.queryString}"
        assertEquals(400, done.response.status, name)
        assertEquals("no-store", done.response.getHeader("Cache-Control"), name)
        assertTrue(done.response.contentAsString.startsWith("""{"code":"$code","""), done.response.contentAsString)
        assertEquals(before, calls.size, name)
    }

    private fun page(request: AnalysisRequest) = when (request) {
        is AnalysisRequest.RunsList -> request.page to request.size
        is AnalysisRequest.MetricPairsList -> request.page to request.size
        is AnalysisRequest.ReviewUnitsList -> request.page to request.size
        is AnalysisRequest.ReviewUnitEvidenceRead -> request.page to request.size
        else -> error("Not a list")
    }

    private fun atLimit(size: Int): String {
        val prefix = """{"analysisConfig":{"a":""""
        val suffix = """"}}"""
        return prefix + "x".repeat(size - prefix.length - suffix.length) + suffix
    }
}
