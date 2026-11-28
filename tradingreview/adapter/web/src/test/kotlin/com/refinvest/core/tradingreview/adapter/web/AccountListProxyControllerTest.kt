package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.account.TradingAccountController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.AccountListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.account.create.CreateTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.delete.DeleteTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.get.GetTradingAccountUseCase
import com.refinvest.core.tradingreview.port.inbound.account.list.ListTradingAccountsUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyAccountListUseCase
import java.net.URI
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class AccountListProxyControllerTest {
    private fun mvc(proxy:ProxyAccountListUseCase)=MockMvcBuilders.standaloneSetup(
        TradingAccountController(CreateTradingAccountUseCase{error("legacy create")},GetTradingAccountUseCase{error("legacy get")},
            ListTradingAccountsUseCase{error("legacy list")},DeleteTradingAccountUseCase{error("legacy delete")},accountListProxy=proxy),
    ).setControllerAdvice(TradingReviewExceptionHandler()).build()

    @Test fun `metadata preparation alone keeps legacy list selection and numeric defaults`() {
        var calls = 0
        val controller = TradingAccountController(
            CreateTradingAccountUseCase { error("legacy create") }, GetTradingAccountUseCase { error("legacy get") },
            ListTradingAccountsUseCase { query ->
                calls++
                assertEquals(0, query.page)
                assertEquals(20, query.size)
                com.refinvest.core.tradingreview.port.inbound.pagination.TradingPage(emptyList(), query.page, query.size, 0)
            }, DeleteTradingAccountUseCase { error("legacy delete") },
            ownerQueryProxy = com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyOwnerMetadataUseCase { error("metadata must not grant list") },
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(TradingReviewExceptionHandler()).build()
        for (path in listOf("/trading-accounts", "/trading-accounts?page=&size=20")) {
            mvc.perform(get(URI(path))).andExpect(status().isOk).andExpect(request().asyncNotStarted())
                .andExpect(jsonPath("$.items").isEmpty)
        }
        assertEquals(2, calls)
    }

    @Test fun `selected list proxy returns exact page DTO without invoking legacy and preserves bigint total`() {
        val mvc=mvc {q ->
            assertEquals(0,q.page);assertEquals(1,q.size)
            val item=AccountListResult.Item("9223372036854775807","BINANCE","계정","ARCHIVED",Instant.parse("2026-11-28T00:00:00Z"))
            AccountListCall.completed(AccountListResult.Page(listOf(item),q.page,q.size,Long.MAX_VALUE))
        }
        val pending=mvc.perform(get(URI("/trading-accounts?size=1")).header("X-Owner-ID","forged"))
            .andExpect(request().asyncStarted()).andReturn()
        mvc.perform(asyncDispatch(pending)).andExpect(status().isOk).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.items[0].id").value("9223372036854775807"))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("\"total\":9223372036854775807")))
            .andExpect(jsonPath("$.ownerId").doesNotExist()).andExpect(jsonPath("$.items[0].ownerId").doesNotExist())
    }

    @Test fun `invalid raw query is rejected before proxy and Spring numeric normalization`() {
        val mvc=mvc{error("must not call")}
        for(raw in listOf("page=","size=","page=01","page=-0","page=+1","page=%2B1","page=1e0","page=1.0",
            "page=2147483648","size=0","size=101","page=0&page=0","page=0&%70age=0","ownerId=1","page=%FF","page=%2531","page=1&&size=20")) {
            mvc.perform(get(URI("/trading-accounts?$raw"))).andExpect(status().isBadRequest)
                .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
        }
        mvc.perform(head("/trading-accounts")).andExpect(status().isNotFound)
        mvc.perform(get("/trading-accounts").content("x")).andExpect(status().isBadRequest)
        mvc.perform(get("/trading-accounts").header("Content-Encoding","identity")).andExpect(status().isBadRequest)
    }

    @Test fun `selected failure never falls back and collection errors are safe bad gateway`() {
        for((kind,status)in listOf(OwnerMetadataFailure.RESOURCE_NOT_FOUND to 502,OwnerMetadataFailure.RESOURCE_DELETED to 502,
            OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to 502,OwnerMetadataFailure.MEMBER_ACCESS_DENIED to 403,
            OwnerMetadataFailure.AUTHORITY_UNAVAILABLE to 503,OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to 504)) {
            val mvc=mvc{AccountListCall.completed(AccountListResult.Failure(kind))}
            val pending=mvc.perform(get("/trading-accounts")).andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(status)).andExpect(header().string("Cache-Control","no-store"))
                .andExpect(header().doesNotExist("WWW-Authenticate")).andExpect(jsonPath("$.traceId").isNotEmpty())
        }
    }
}
