package com.refinvest.core.tradingreview.adapter.web

import com.refinvest.core.tradingreview.adapter.web.book.TradingAccountBookController
import com.refinvest.core.tradingreview.adapter.web.error.TradingReviewExceptionHandler
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListCall
import com.refinvest.core.tradingreview.port.common.ownerquery.BookListResult
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataFailure
import com.refinvest.core.tradingreview.port.inbound.book.create.CreateTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.book.list.ListTradingBooksUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import java.net.URI
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.*
import org.springframework.test.web.servlet.setup.MockMvcBuilders

class BookListProxyControllerTest {
    private val path = "/trading-accounts/9223372036854775806/books"
    private fun mvc(proxy: ProxyBookListUseCase) = MockMvcBuilders.standaloneSetup(
        TradingAccountBookController(
            CreateTradingBookUseCase { error("legacy create") },
            ListTradingBooksUseCase { error("legacy list must not run") }, proxy,
        ),
    ).setControllerAdvice(TradingReviewExceptionHandler()).build()

    @Test
    fun `selected Book proxy returns nine fields bigint total and no latest pointer`() {
        val mvc = mvc { query ->
            assertEquals(9223372036854775806, query.accountId)
            assertEquals(0, query.page)
            assertEquals(1, query.size)
            val item = BookListResult.Item(
                Long.MAX_VALUE.toString(), query.accountId.toString(), "BINANCE", "LINEAR_PERPETUAL",
                "ONE_WAY", "USDT", "Asia/Seoul", "ARCHIVED", Instant.parse("2026-11-29T00:00:00Z"),
            )
            BookListCall.completed(BookListResult.Page(listOf(item), query.page, query.size, Long.MAX_VALUE))
        }
        val pending = mvc.perform(get(URI("$path?size=1")).header("X-Owner-ID", "foreign"))
            .andExpect(request().asyncStarted()).andReturn()
        mvc.perform(asyncDispatch(pending)).andExpect(status().isOk)
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.items[0].id").value(Long.MAX_VALUE.toString()))
            .andExpect(jsonPath("$.items[0].tradingAccountId").value("9223372036854775806"))
            .andExpect(jsonPath("$.items[0].displayName").doesNotExist())
            .andExpect(jsonPath("$.items[0].latestRevisionId").doesNotExist())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("\"total\":9223372036854775807")))
    }

    @Test
    fun `raw parent and paging are checked before numeric normalization or proxy calls`() {
        val mvc = mvc { error("must not proxy malformed input") }
        for (parent in listOf("0", "01", "-1", "+1", "1.0", "1e0", "9223372036854775808", "%2531", "%EF%BC%91")) {
            mvc.perform(get(URI("/trading-accounts/$parent/books"))).andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("INVALID_REQUEST"))
        }
        for (query in listOf("page=", "size=", "page=01", "page=-0", "page=+1", "page=%2B1", "page=1e0",
            "page=2147483648", "size=0", "size=101", "page=0&page=0", "page=0&%70age=0", "ownerId=1", "page=%FF")) {
            mvc.perform(get(URI("$path?$query"))).andExpect(status().isBadRequest)
                .andExpect(header().string("Cache-Control", "no-store"))
        }
        mvc.perform(head(path)).andExpect(status().isNotFound)
        mvc.perform(get(path).content("x")).andExpect(status().isBadRequest)
        mvc.perform(get(path).header("Content-Encoding", "identity")).andExpect(status().isBadRequest)
    }

    @Test
    fun `parent errors remain resource errors while failures never invoke legacy fallback`() {
        for ((kind, status) in listOf(
            OwnerMetadataFailure.RESOURCE_NOT_FOUND to 404, OwnerMetadataFailure.RESOURCE_DELETED to 410,
            OwnerMetadataFailure.MEMBER_ACCESS_DENIED to 403, OwnerMetadataFailure.UPSTREAM_SERVICE_ERROR to 502,
            OwnerMetadataFailure.AUTHORITY_UNAVAILABLE to 503, OwnerMetadataFailure.REQUEST_DEADLINE_EXCEEDED to 504,
        )) {
            val mvc = mvc { BookListCall.completed(BookListResult.Failure(kind)) }
            val pending = mvc.perform(get(path)).andExpect(request().asyncStarted()).andReturn()
            mvc.perform(asyncDispatch(pending)).andExpect(status().`is`(status))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().doesNotExist("WWW-Authenticate"))
        }
    }

    @Test
    fun `unselected Book proxy retains legacy first value defaults and parent conversion`() {
        var calls = 0
        val controller = TradingAccountBookController(
            CreateTradingBookUseCase { error("unused") },
            ListTradingBooksUseCase { query ->
                calls++
                assertEquals(1, query.accountId.value)
                assertEquals(0, query.page)
                assertEquals(20, query.size)
                com.refinvest.core.tradingreview.port.inbound.pagination.TradingPage(emptyList(), query.page, query.size, 0)
            },
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(TradingReviewExceptionHandler()).build()
        for (path in listOf("/trading-accounts/01/books", "/trading-accounts/1/books?page=&size=20")) {
            mvc.perform(get(URI(path))).andExpect(status().isOk).andExpect(request().asyncNotStarted())
                .andExpect(jsonPath("$.items").isEmpty)
        }
        assertEquals(2, calls)
    }
}
