package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.account.AccountCreateBodyAdvice
import com.refinvest.core.tradingreview.adapter.web.account.TradingAccountController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateCall
import com.refinvest.core.tradingreview.port.common.accountcreate.AccountCreateResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.account.create.CreateTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.create.ProxyAccountCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.DeleteTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.get.GetTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.list.ListTradingAccountsUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class AccountCreateProxyControllerTest {
    @Test
    fun `selected POST preserves the input and exact relayed bytes incl unknown without legacy fallback`() {
        for ((status, body) in listOf(
            201 to """{ "id":"9223372036854775807", "venue":"BINANCE","displayName":" 원문 😀 ","status":"ARCHIVED","createdAt":"2026-11-30T00:00:00.000001Z" }""",
            503 to """{ "traceId":"12345678901234567890123456789012","code":"CREATE_ACCOUNT_OUTCOME_UNKNOWN","message":"계정 생성 결과를 확인할 수 없습니다. 같은 키와 입력으로 다시 시도해 주세요.","retryable":true }""",
        )) {
            val mvc = mvc { command ->
                assertEquals("BINANCE", command.venue)
                assertEquals(" 원문 😀 ", command.displayName)
                assertEquals("original.Key", command.idempotencyKey)
                AccountCreateCall.completed(AccountCreateResult.Relay(status, body.toByteArray()))
            }
            val pending = mvc.perform(request("""{"venue":"BINANCE","displayName":" 원문 😀 "}""").header("Idempotency-Key", "original.Key"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(status)).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().bytes(body.toByteArray()))
        }
    }

    @Test
    fun `malformed body and duplicate idempotency headers fail before proxy selection`() {
        val mvc = mvc { error("must not dispatch") }
        val valid = """{"venue":"BINANCE","displayName":"name"}"""
        for (bad in listOf(
            """{"venue":"BINANCE","displayName":"first","displayName":"second"}""",
            """{"venue":"BINANCE","displayName":"first","ownerId":"1"}""",
            """{"venue":"BINANCE","displayName":"\uD800"}""",
            """{"venue":"BINANCE","displayName":"\u0000"}""",
            """{"venue":"BINANCE","displayName":"${"😀".repeat(50)}a"}""",
            valid + "{}",
        )) {
            mvc.perform(request(bad).header("Idempotency-Key", "original.Key"))
                .andExpect(status().isBadRequest).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        for (keys in listOf(emptyArray(), arrayOf("first", "second"), arrayOf("invalid,key"))) {
            val post = request(valid)
            if (keys.isNotEmpty()) post.header("Idempotency-Key", *keys)
            mvc.perform(post).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        }
    }

    @Test
    fun `local relay loss and deadline return safe distinct dispositions`() {
        for ((kind, status) in listOf(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to 502, OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to 504)) {
            val mvc = mvc { AccountCreateCall.completed(AccountCreateResult.Failure(kind)) }
            val pending = mvc.perform(request("""{"venue":"BINANCE","displayName":"name"}""").header("Idempotency-Key", "original.Key"))
                .andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(status))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value(kind.name))
        }
    }

    private fun mvc(proxy: ProxyAccountCreateUseCase) = MockMvcBuilders.standaloneSetup(
        TradingAccountController(
            CreateTradingAccountUseCase { error("legacy create selected") }, GetTradingAccountUseCase { error("legacy get selected") },
            ListTradingAccountsUseCase { error("legacy list selected") }, DeleteTradingAccountUseCase { error("legacy delete selected") },
            accountCreateProxy = proxy,
        ),
    ).setControllerAdvice(AccountCreateBodyAdvice(proxy), TradingReviewExceptionHandler(accountCreateProxy = proxy)).build()

    private fun request(body: String) = post("/trading-accounts").contentType("application/json").content(body)
        .header("traceparent", "00-12345678901234567890123456789012-1234567890123456-01")
}
