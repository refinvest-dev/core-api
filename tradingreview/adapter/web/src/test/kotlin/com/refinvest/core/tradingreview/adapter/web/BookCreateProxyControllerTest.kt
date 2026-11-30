package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.book.BookCreateBodyAdvice
import com.refinvest.core.tradingreview.adapter.web.book.TradingAccountBookController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.domain.valueobject.TradingBookId
import com.refinvest.core.tradingreview.domain.valueobject.TradingLifecycleStatus
import com.refinvest.core.tradingreview.domain.valueobject.TradingVenue
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateCall
import com.refinvest.core.tradingreview.port.common.bookcreate.BookCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.book.TradingBookResult
import com.refinvest.core.tradingreview.port.inbound.book.create.CreateTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.book.list.ListTradingBooksUseCase
import com.refinvest.core.tradingreview.port.inbound.pagination.TradingPage
import java.net.URI
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class BookCreateProxyControllerTest {
    private val parent = 9223372036854775806L
    private val path = "/trading-accounts/$parent/books"
    private val trace = "12345678901234567890123456789012"
    private val input = """{"displayName":" 원문 😀 ","productFamily":"LINEAR_PERPETUAL","positionMode":"ONE_WAY","settlementAsset":"USDT","reviewTimezone":"SystemV/EST5"}"""

    @Test
    fun `selected POST preserves the parent input key and exact accepted response bytes`() {
        val raw = mapOf(
            201 to """{ "id":"9223372036854775807","tradingAccountId":"$parent","venue":"BINANCE","productFamily":"LINEAR_PERPETUAL","positionMode":"ONE_WAY","settlementAsset":"USDT","reviewTimezone":"SystemV/EST5","status":"ACTIVE","createdAt":"2026-11-30T00:00:00Z" }""",
            503 to """{ "traceId":"$trace","code":"CREATE_BOOK_OUTCOME_UNKNOWN","message":"Book 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.","retryable":true }""",
        )
        for ((code, response) in raw) {
            val mvc = mvc(proxy = { command ->
                assertEquals(parent, command.accountId)
                assertEquals(" 원문 😀 ", command.displayName)
                assertEquals("SystemV/EST5", command.reviewTimezone)
                assertEquals("same.Key", command.idempotencyKey)
                BookCreateCall.completed(BookCreateResult.Relay(code, response.toByteArray()))
            })
            val accepted = mvc.perform(postRequest().header("Idempotency-Key", "same.Key").header("X-Owner-ID", "17"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(accepted)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(response.toByteArray()))
        }
    }

    @Test
    fun `selected POST rejects noncanonical paths and unsafe payloads before calling Go`() {
        val mvc = mvc(proxy = { error("invalid request reached the proxy") })
        for (invalid in listOf("0", "01", "-1", "+1", "%31", "9223372036854775808")) {
            mvc.perform(postRequest(path = "/trading-accounts/$invalid/books").header("Idempotency-Key", "same.Key"))
                .andExpect(status().isBadRequest).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        for (body in listOf(input + "{}", input.replace(" 원문 😀 ", "😀".repeat(50) + "a"), input.replace("SystemV/EST5", " "),
            input.dropLast(1) + ",\"ownerId\":\"17\"}", input.dropLast(1) + ",\"\\u0072eviewTimezone\":\"UTC\"}",
            input.replace("SystemV/EST5", "\\uD800"), input.replace("ONE_WAY", "HEDGE"))) {
            mvc.perform(postRequest(body).header("Idempotency-Key", "same.Key"))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        mvc.perform(postRequest(path = "$path?ownerId=17").header("Idempotency-Key", "same.Key"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        mvc.perform(postRequest().contentType("text/plain").header("Idempotency-Key", "same.Key"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        for (keys in listOf(emptyArray(), arrayOf("one", "two"), arrayOf("wrong,key"))) {
            val post = postRequest()
            if (keys.isNotEmpty()) post.header("Idempotency-Key", *keys)
            mvc.perform(post).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        }
    }

    @Test
    fun `transport failure returns safe retry envelopes without entering legacy create`() {
        for ((kind, code) in listOf(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to 502, OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to 504)) {
            val mvc = mvc(proxy = { BookCreateCall.completed(BookCreateResult.Failure(kind)) })
            val accepted = mvc.perform(postRequest().header("Idempotency-Key", "same.Key"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(accepted)).andExpect(status().`is`(code)).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value(kind.name)).andExpect(jsonPath("$.retryable").value(true))
        }
    }

    @Test
    fun `unselected POST keeps legacy handling and Book GET retains its existing handler`() {
        val legacy = mvc(proxy = null, legacy = { command ->
            assertEquals(1L, command.accountId.value)
            assertEquals("legacy.Key", command.key)
            TradingBookResult(
                TradingBookId(2), command.accountId, TradingVenue.BINANCE, command.displayName, command.productFamily,
                command.positionMode, command.settlementAsset, command.reviewTimezone, TradingLifecycleStatus.ACTIVE,
                Instant.parse("2026-11-30T00:00:00Z"),
            )
        })
        legacy.perform(postRequest(path = "/trading-accounts/01/books").header("Idempotency-Key", "legacy.Key"))
            .andExpect(status().isCreated).andExpect(request().asyncNotStarted()).andExpect(jsonPath("$.id").value("2"))
        legacy.perform(postRequest().contentType("text/plain").header("Idempotency-Key", "legacy.Key"))
            .andExpect(status().isUnsupportedMediaType)

        mvc(proxy = { error("GET selected the POST proxy") }).perform(get(path)).andExpect(status().isOk)
            .andExpect(jsonPath("$.items").isEmpty)
    }

    private fun mvc(proxy: ProxyBookCreateUseCase?, legacy: CreateTradingBookUseCase = CreateTradingBookUseCase { error("legacy create selected") }) =
        MockMvcBuilders.standaloneSetup(TradingAccountBookController(legacy,
            ListTradingBooksUseCase { TradingPage(emptyList(), it.page, it.size, 0) }, bookCreateProxy = proxy,
        )).setControllerAdvice(BookCreateBodyAdvice(proxy), TradingReviewExceptionHandler(bookCreateProxy = proxy)).build()

    private fun postRequest(body: String = input, path: String = this.path) = post(URI(path)).contentType("application/json").content(body)
        .header("traceparent", "00-$trace-1234567890123456-01")
}
