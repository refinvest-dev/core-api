package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportRetryProxyController
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ImportRetryProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.retry.ProxyImportRetryUseCase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class ImportRetryProxyControllerTest {
    private val calls = mutableListOf<ImportRetryProxyCommand>()
    private var reply: ImportSessionRelayResult = ImportSessionRelayResult.Relay(202, """{ "id": "31" }""".toByteArray())
    private val mvc = MockMvcBuilders.standaloneSetup(ImportRetryProxyController(ProxyImportRetryUseCase {
        calls.add(it)
        ImportSessionRelayCall.completed(reply)
    })).build()

    @Test
    fun `relays one bodiless retry and returns the original 202 bytes with no-store`() {
        val admitted = mvc.perform(retry("/trading-import-sessions/${Long.MAX_VALUE}/retry", "Mixed.Case~-9_")
            .header("traceparent", "00-${"1".repeat(32)}-${"2".repeat(16)}-01")).andExpect(request().asyncStarted()).andReturn()
        mvc.perform(asyncDispatch(admitted)).andExpect(status().isAccepted).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(content().contentType(MediaType.APPLICATION_JSON)).andExpect(content().bytes((reply as ImportSessionRelayResult.Relay).body))
        assertEquals(Long.MAX_VALUE, calls.single().sessionId)
        assertEquals("Mixed.Case~-9_", calls.single().idempotencyKey)
        assertTrue(calls.single().traceParent!!.startsWith("00-${"1".repeat(32)}-"))
    }

    @Test
    fun `rejects any body, query or other spelling of the path without a downstream call`() {
        for (wire in listOf("{}", " ", "null")) rejected(retry().contentType(MediaType.APPLICATION_JSON).content(wire))
        rejected(retry().header("Transfer-Encoding", "chunked"))
        rejected(retry().header("Content-Encoding", "gzip"))
        rejected(retry().header("Trailer", "x"))
        rejected(retry("/trading-import-sessions/31/retry?x=1"))
        for (id in listOf("007", "+7", "0x7", "0", "-1", "9223372036854775808", "1.0", "abc", "%37")) rejected(retry("/trading-import-sessions/$id/retry"))
        mvc.perform(retry("/trading-import-sessions/31/retry;a=b")).andExpect(status().is4xxClientError)
        assertEquals(emptyList<ImportRetryProxyCommand>(), calls)
    }

    @Test
    fun `requires one well formed idempotency key`() {
        for (headers in listOf(emptyList(), listOf("a", "b"), listOf(""), listOf("a b"), listOf("a".repeat(129)), listOf("한글"))) {
            val builder = post("/trading-import-sessions/31/retry")
            headers.forEach { builder.header("Idempotency-Key", it) }
            mvc.perform(builder).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        }
        assertEquals(emptyList<ImportRetryProxyCommand>(), calls)
    }

    @Test
    fun `maps adapter failures and relays the reupload guidance unchanged`() {
        val failures = mapOf(
            OwnerMetadataFailure.INVALID_REQUEST to (400 to "REQUEST_INVALID"),
            OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE to (503 to "TRADING_REVIEW_UNAVAILABLE"),
            OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to (504 to "REQUEST_DEADLINE_EXCEEDED"),
            OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to (502 to "UPSTREAM_SERVICE_ERROR"),
        )
        for ((kind, expected) in failures) {
            reply = ImportSessionRelayResult.Failure(kind)
            mvc.perform(asyncDispatch(mvc.perform(retry()).andReturn())).andExpect(status().`is`(expected.first))
                .andExpect(jsonPath("$.code").value(expected.second)).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.traceId").isString).andExpect(jsonPath("$.retryable").value(expected.first in 502..504))
        }
        val gone = """{"code":"SOURCE_ARTIFACT_EXPIRED","message":"원본을 다시 업로드해 주세요.","traceId":"t","retryable":false,
            "userAction":"REUPLOAD_REQUIRED","occurredAt":"2026-12-29T00:00:00Z"}""".toByteArray()
        reply = ImportSessionRelayResult.Relay(410, gone)
        mvc.perform(asyncDispatch(mvc.perform(retry()).andReturn())).andExpect(status().isGone).andExpect(content().bytes(gone))
            .andExpect(header().string("Cache-Control", "no-store"))
    }

    private fun rejected(request: MockHttpServletRequestBuilder) {
        mvc.perform(request).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.retryable").value(false))
    }

    private fun retry(path: String = "/trading-import-sessions/31/retry", key: String = "original-key"): MockHttpServletRequestBuilder =
        post(path).header("Idempotency-Key", key)
}
