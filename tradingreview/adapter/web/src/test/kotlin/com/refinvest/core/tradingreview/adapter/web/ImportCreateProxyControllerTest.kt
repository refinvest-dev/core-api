package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportCreateProxyController
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ImportCreateProxyCommand
import com.refinvest.core.tradingreview.port.inbound.importsession.create.ProxyImportCreateUseCase
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class ImportCreateProxyControllerTest {
    private val calls = mutableListOf<ImportCreateProxyCommand>()
    private val response = """{ "id": "135" }""".toByteArray()
    private val body = """{"sourceTimezone":"UTC","reviewTimezone":"UTC","declaredPositionMode":"ONE_WAY"}"""
    private val mvc = MockMvcBuilders.standaloneSetup(ImportCreateProxyController(ProxyImportCreateUseCase {
        calls.add(it)
        ImportSessionRelayCall.completed(ImportSessionRelayResult.Relay(201, response))
    })).build()

    @Test
    fun `passes the original body and key and returns the original reply bytes`() {
        val wire = body.dropLast(1) + ",\"clientRequestReference\":\" ${"😀".repeat(98)} \"}"
        val admitted = mvc.perform(request(wire)).andExpect(request().asyncStarted()).andReturn()
        mvc.perform(asyncDispatch(admitted)).andExpect(status().isCreated).andExpect(content().bytes(response))
        val call = calls.single()
        assertEquals("original-key", call.idempotencyKey)
        assertEquals(17L, call.bookId)
        assertArrayEquals(wire.toByteArray(), call.body)
    }

    @Test
    fun `rejects invalid wire without making a downstream call`() {
        for (wire in listOf(body + " ".repeat(8193), body.replace("\"UTC\"", "null"), body.dropLast(1) + ",\"sourceTimezone\":\"UTC\"}",
            body.dropLast(1) + ",\"clientRequestReference\":\"\\ud800\"}", body.dropLast(1) + ",\"clientRequestReference\":\"${"😀".repeat(101)}\"}")) {
            mvc.perform(request(wire)).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        mvc.perform(request(body, "/trading-books/017/imports")).andExpect(status().isBadRequest)
        mvc.perform(request(body).header("Idempotency-Key", "another")).andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_INVALID"))
        assertEquals(emptyList<ImportCreateProxyCommand>(), calls)
    }

    private fun request(wire: String, path: String = "/trading-books/17/imports") =
        post(path).contentType(MediaType.APPLICATION_JSON).header("Idempotency-Key", "original-key").content(wire.toByteArray())
}
