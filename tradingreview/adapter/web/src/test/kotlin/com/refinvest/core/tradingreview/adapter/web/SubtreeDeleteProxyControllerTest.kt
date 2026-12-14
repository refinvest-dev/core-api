package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.account.TradingAccountController
import com.refinvest.core.tradingreview.adapter.web.book.TradingBookController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteCall
import com.refinvest.core.tradingreview.port.common.deletion.SubtreeDeleteResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.shared.kernel.member.MemberId
import com.refinvest.core.tradingreview.port.inbound.account.delete.DeleteTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.ProxyAccountDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.deletion.TradingDeletion
import com.refinvest.core.tradingreview.port.inbound.book.delete.DeleteTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.get.GetTradingBookUseCase
import java.net.URI
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class SubtreeDeleteProxyControllerTest {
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
                SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(code, raw))
            }
            val pending = mvc.perform(delete(path).header("Idempotency-Key", "same.Key")
                .header("traceparent", "00-$trace-1234567890123456-01"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(raw))
        }
        val unavailable = mvc { SubtreeDeleteCall.completed(SubtreeDeleteResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)) }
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

    @Test
    fun `selected Account DELETE preserves the response and never calls legacy deletion`() {
        val raw = """{ "marker":"접수 원문" }""".toByteArray()
        for (code in listOf(202, 409, 503)) {
            val mvc = accountMvc(ProxyAccountDeleteUseCase { command ->
                assertEquals(book, command.accountId)
                assertEquals("same.Key", command.idempotencyKey)
                assertEquals(trace, command.traceParent?.split('-')?.get(1))
                SubtreeDeleteCall.completed(SubtreeDeleteResult.Relay(code, raw))
            })
            val pending = mvc.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "same.Key")
                .header("traceparent", "00-$trace-1234567890123456-01"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(code))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(raw))
        }
        val invalid = accountMvc(ProxyAccountDeleteUseCase { error("Invalid request reached Go relay") })
        invalid.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "one", "two"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        invalid.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "same.Key").content("{}"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
    }

    @Test
    fun `unselected Account DELETE keeps the legacy response and missing key error`() {
        val now = Instant.parse("2026-12-03T03:00:00Z")
        val legacy = accountMvc(null, DeleteTradingAccountUseCase { command ->
            assertEquals(book, command.id.value)
            assertEquals("same.Key", command.key)
            TradingDeletion(19, MemberId(1), "TRADING_ACCOUNT", book, "ACCOUNT_SUBTREE", "REQUESTED",
                1, 1, 3, now, now, now, now.plusSeconds(720 * 3600))
        })
        legacy.perform(delete("/trading-accounts/$book").header("Idempotency-Key", "same.Key"))
            .andExpect(status().isAccepted).andExpect(jsonPath("$.id").value("19"))
        legacy.perform(delete("/trading-accounts/$book"))
            .andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
    }

    private fun accountMvc(
        proxy: ProxyAccountDeleteUseCase?,
        legacy: DeleteTradingAccountUseCase = DeleteTradingAccountUseCase { error("Legacy delete selected") },
    ) = MockMvcBuilders.standaloneSetup(TradingAccountController(
        { error("Unexpected Account create") }, { error("Unexpected Account get") }, { error("Unexpected Account list") },
        legacy, accountDeleteProxy = proxy,
    )).setControllerAdvice(TradingReviewExceptionHandler()).build()

    private fun mvc(proxy: ProxyBookDeleteUseCase) = MockMvcBuilders.standaloneSetup(TradingBookController(
        GetTradingBookUseCase { error("Book metadata selected") },
        DeleteTradingBookUseCase { error("Legacy delete selected") },
        bookDeleteProxy = proxy,
    )).setControllerAdvice(TradingReviewExceptionHandler()).build()
}
