package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionGetProxyController
import com.refinvest.core.tradingreview.adapter.web.importsession.ImportSessionGetProxyHeadersFilter
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall
import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ImportSessionGetProxyQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.get.ProxyImportSessionGetUseCase
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.head
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.request
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class ImportSessionGetProxyControllerTest {
    private val path = "/trading-import-sessions/135"
    private val calls = mutableListOf<ImportSessionGetProxyQuery>()
    private val body = """{ "id": "135" }""".toByteArray()
    private var reply: ImportSessionRelayResult = ImportSessionRelayResult.Relay(200, body)
    private val mvc = MockMvcBuilders.standaloneSetup(ImportSessionGetProxyController(ProxyImportSessionGetUseCase {
        calls.add(it)
        ImportSessionRelayCall.completed(reply)
    })).addFilters<org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder>(ImportSessionGetProxyHeadersFilter()).build()

    @Test
    fun `relays exact reply bytes with trace and no-store`() {
        val trace = "00-" + "a".repeat(32) + "-" + "b".repeat(16) + "-01"
        val received = mvc.perform(get(path).header("traceparent", trace))
            .andExpect(request().asyncStarted()).andReturn()
        mvc.perform(asyncDispatch(received)).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(content().bytes(body))
        assertEquals(135L, calls.single().sessionId)
        assertEquals("a".repeat(32), calls.single().traceParent?.split('-')?.get(1))
    }

    @Test
    fun `rejects command input and invalid path before relaying`() {
        for (invalid in listOf(get("/trading-import-sessions/0135"), get("/trading-import-sessions/9223372036854775808"),
            get(path).queryParam("ownerId", "7"), get(path).content("{}"), get(path).header("Transfer-Encoding", "chunked"))) {
            mvc.perform(invalid).andExpect(status().isBadRequest).andExpect(jsonPath("$.code").value("REQUEST_INVALID"))
        }
        mvc.perform(head(path)).andExpect(status().isNotFound)
        assertEquals(emptyList<ImportSessionGetProxyQuery>(), calls)
    }

    @Test
    fun `maps unusable upstream replies to a safe 502`() {
        reply = ImportSessionRelayResult.Failure(OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR)
        val received = mvc.perform(get(path)).andExpect(request().asyncStarted()).andReturn()
        mvc.perform(asyncDispatch(received)).andExpect(status().isBadGateway)
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.code").value("UPSTREAM_SERVICE_ERROR"))
    }
}
