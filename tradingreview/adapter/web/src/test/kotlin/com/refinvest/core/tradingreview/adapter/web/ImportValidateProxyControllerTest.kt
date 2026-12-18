package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportValidateProxyController
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ImportValidateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.validate.ProxyImportValidateUseCase
import org.junit.jupiter.api.Assertions.assertArrayEquals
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

class ImportValidateProxyControllerTest {
    private val calls = mutableListOf<ImportValidateProxyCommand>()
    private var reply: ImportSessionRelayResult = ImportSessionRelayResult.Relay(202, """{ "id": "31" }""".toByteArray())
    private val mvc = MockMvcBuilders.standaloneSetup(ImportValidateProxyController(ProxyImportValidateUseCase {
        calls.add(it)
        ImportSessionRelayCall.completed(reply)
    })).build()
    private val target = """{"targetVersionSet":{"versionSetHash":"${"a".repeat(64)}","normalizer":{"adapterVersion":"v1"}}}"""

    @Test
    fun `passes each accepted body byte for byte and returns the original 202 bytes with no-store`() {
        val wires = listOf("{}", " { } ", """{"targetVersionSet":null}""", target, "$target\n", """{"targetVersionSet":{}}""")
        for (wire in wires) {
            val admitted = mvc.perform(request(wire)).andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(admitted)).andExpect(status().isAccepted).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentType(MediaType.APPLICATION_JSON)).andExpect(content().bytes((reply as ImportSessionRelayResult.Relay).body))
        }
        assertEquals(wires.size, calls.size)
        wires.zip(calls).forEach { (wire, call) ->
            assertArrayEquals(wire.toByteArray(), call.body)
            assertEquals(31L, call.sessionId)
            assertEquals("original-key", call.idempotencyKey)
        }
    }

    @Test
    fun `accepts the exact positive int64 maximum and a utf-8 charset and carries the trace`() {
        val admitted = mvc.perform(request("{}", "/trading-import-sessions/${Long.MAX_VALUE}/validation")
            .contentType("application/json; charset=UTF-8").header("traceparent", "00-${"1".repeat(32)}-${"2".repeat(16)}-01"))
            .andExpect(request().asyncStarted()).andReturn()
        mvc.perform(asyncDispatch(admitted)).andExpect(status().isAccepted)
        assertEquals(Long.MAX_VALUE, calls.single().sessionId)
        assertTrue(calls.single().traceParent!!.startsWith("00-${"1".repeat(32)}-"))
    }

    @Test
    fun `rejects malformed bodies without a downstream call`() {
        val oversized = """{"targetVersionSet":{"a":"${"x".repeat(65_536)}"}}"""
        val invalid = listOf(
            "", " ", "null", "[]", "1", "\"x\"", "{", "{} {}", "{}x", """{"other":1}""", """{"targetVersionSet":null,"other":1}""",
            """{"targetVersionSet":"x"}""", """{"targetVersionSet":[]}""", """{"targetVersionSet":1}""", """{"targetVersionSet":1.5}""",
            """{"targetVersionSet":true}""", """{"targetVersionSet":{},"targetVersionSet":null}""", """{"targetVersionSet":{"a":1,"a":2}}""",
            """{"TargetVersionSet":{}}""", oversized,
        )
        for (wire in invalid) {
            mvc.perform(request(wire)).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.retryable").value(false))
        }
        // Not UTF-8, wrong media type or charset, unsupported framing headers (MockMvc cannot send a repeated Content-Type).
        mvc.perform(request("{}").content(byteArrayOf('{'.code.toByte(), 0xC3.toByte(), '}'.code.toByte()))).andExpect(status().isBadRequest)
        mvc.perform(request("{}").contentType("text/plain")).andExpect(status().isBadRequest)
        mvc.perform(request("{}").contentType("application/json; charset=ISO-8859-1")).andExpect(status().isBadRequest)
        mvc.perform(request("{}").header("Content-Encoding", "gzip")).andExpect(status().isBadRequest)
        mvc.perform(post("/trading-import-sessions/31/validation").header("Idempotency-Key", "original-key"))
            .andExpect(status().isBadRequest)
        assertEquals(emptyList<ImportValidateProxyCommand>(), calls)
    }

    @Test
    fun `accepts a body exactly at the Go limit`() {
        val prefix = """{"targetVersionSet":{"a":""""
        val suffix = """"}}"""
        val wire = prefix + "x".repeat(65_536 - prefix.length - suffix.length) + suffix
        assertEquals(65_536, wire.toByteArray().size)
        mvc.perform(request(wire)).andExpect(request().asyncStarted())
        assertEquals(65_536, calls.single().body.size)
    }

    @Test
    fun `relays only the canonical path and rejects the legacy Spring spellings`() {
        for (id in listOf("007", "+7", "0x7", "0", "-1", "9223372036854775808", "1.0", "abc", "%37")) {
            mvc.perform(request("{}", "/trading-import-sessions/$id/validation")).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        mvc.perform(request("{}", "/trading-import-sessions/31/validation?x=1")).andExpect(status().isBadRequest)
        mvc.perform(request("{}", "/trading-import-sessions/31/validation;a=b")).andExpect(status().is4xxClientError)
        assertEquals(emptyList<ImportValidateProxyCommand>(), calls)
    }

    @Test
    fun `requires one well formed idempotency key`() {
        for (headers in listOf(emptyList(), listOf("a", "b"), listOf(""), listOf("a b"), listOf("a".repeat(129)), listOf("한글"))) {
            val builder = post("/trading-import-sessions/31/validation").contentType("application/json").content("{}")
            headers.forEach { builder.header("Idempotency-Key", it) }
            mvc.perform(builder).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        }
        assertEquals(emptyList<ImportValidateProxyCommand>(), calls)
        // The key is relayed with its original case and punctuation.
        mvc.perform(request("{}", key = "Mixed.Case~-9_")).andExpect(request().asyncStarted())
        assertEquals("Mixed.Case~-9_", calls.single().idempotencyKey)
    }

    @Test
    fun `maps adapter failures and relays registered business errors`() {
        val failures = mapOf(
            OwnerMetadataFailure.INVALID_REQUEST to (400 to "REQUEST_INVALID"),
            OwnerMetadataFailure.OWNER_QUERY_UNAVAILABLE to (503 to "TRADING_REVIEW_UNAVAILABLE"),
            OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to (504 to "REQUEST_DEADLINE_EXCEEDED"),
            OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to (502 to "UPSTREAM_SERVICE_ERROR"),
        )
        for ((kind, expected) in failures) {
            reply = ImportSessionRelayResult.Failure(kind)
            val admitted = mvc.perform(request("{}")).andReturn()
            mvc.perform(asyncDispatch(admitted)).andExpect(status().`is`(expected.first)).andExpect(jsonPath("$.code").value(expected.second))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.message").value("요청을 처리할 수 없습니다."))
                .andExpect(jsonPath("$.traceId").isString).andExpect(jsonPath("$.retryable").value(expected.first in 502..504))
        }
        val concurrent = """{"code":"CONCURRENT_MODIFICATION","message":"요청을 처리할 수 없습니다.","traceId":"t","retryable":true}""".toByteArray()
        reply = ImportSessionRelayResult.Relay(409, concurrent)
        val admitted = mvc.perform(request("{}")).andReturn()
        mvc.perform(asyncDispatch(admitted)).andExpect(status().isConflict).andExpect(content().bytes(concurrent))
            .andExpect(header().string("Cache-Control", "no-store"))
    }

    private fun request(wire: String, path: String = "/trading-import-sessions/31/validation", key: String = "original-key"): MockHttpServletRequestBuilder =
        post(path).contentType(MediaType.APPLICATION_JSON).header("Idempotency-Key", key).content(wire.toByteArray())
}
