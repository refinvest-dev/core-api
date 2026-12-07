package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.book.TradingBookController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteCall
import com.refinvest.core.tradingreview.port.common.bookdelete.BookDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.book.delete.DeleteTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.get.GetTradingBookUseCase
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class BookDeleteProxyControllerTest {
    private val book = Long.MAX_VALUE
    private val trace = "12345678901234567890123456789012"
    private val path = "/trading-books/$book"

    @Test
    fun `selected DELETE relays status and body and does not fall back on failure`() {
        val raw = """{ "marker":"preserve 원문" }""".toByteArray()
        for (code in listOf(202, 503)) {
            val mvc = mvc { command ->
                assertEquals(book, command.bookId)
                assertEquals("same.Key", command.idempotencyKey)
                assertEquals(trace, command.traceParent?.split('-')?.get(1))
                BookDeleteCall.completed(BookDeleteResult.Relay(code, raw))
            }
            val pending = mvc.perform(delete(path).header("Idempotency-Key", "same.Key")
                .header("traceparent", "00-$trace-1234567890123456-01"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(raw))
        }
        val unavailable = mvc { BookDeleteCall.completed(BookDeleteResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)) }
        val pending = unavailable.perform(delete(path).header("Idempotency-Key", "same.Key"))
            .andExpect(request().asyncStarted()).andReturn()
        unavailable.perform(asyncDispatch(pending)).andExpect(status().isBadGateway)
            .andExpect(jsonPath("$.code").value("UPSTREAM_SERVICE_ERROR")).andExpect(jsonPath("$.retryable").value(true))
    }

    @Test
    fun `invalid path body and key never reach either write path`() {
        val mvc = mvc { error("Invalid request reached Go relay") }
        for (target in listOf("0", "01", "-1", "+1", "%31", "9223372036854775808", "$book?scope=raw")) {
            mvc.perform(delete(URI("/trading-books/$target")).header("Idempotency-Key", "same.Key"))
                .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        mvc.perform(delete(path).header("Idempotency-Key", "same.Key").content("{}"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        for (keys in listOf(emptyArray(), arrayOf("one", "two"), arrayOf("one,two"))) {
            val request = delete(path)
            if (keys.isNotEmpty()) request.header("Idempotency-Key", *keys)
            mvc.perform(request).andExpect(status().isBadRequest).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        }
    }

    private fun mvc(proxy: ProxyBookDeleteUseCase) = MockMvcBuilders.standaloneSetup(TradingBookController(
        GetTradingBookUseCase { error("Book metadata selected") },
        DeleteTradingBookUseCase { error("Legacy delete selected") },
        bookDeleteProxy = proxy,
    )).setControllerAdvice(TradingReviewExceptionHandler()).build()
}
