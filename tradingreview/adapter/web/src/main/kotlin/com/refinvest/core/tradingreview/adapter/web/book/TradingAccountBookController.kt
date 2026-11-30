package com.refinvest.core.tradingreview.adapter.web.book

import com.refinvest.core.tradingreview.adapter.web.pagination.TradingPageResponse
import com.refinvest.core.tradingreview.domain.valueobject.TradingAccountId
import com.refinvest.core.tradingreview.port.inbound.book.create.CreateTradingBookCommand
import com.refinvest.core.tradingreview.port.inbound.book.create.CreateTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.book.create.ProxyBookCreateUseCase
import com.refinvest.core.tradingreview.port.inbound.book.list.ListTradingBooksQuery
import com.refinvest.core.tradingreview.port.inbound.book.list.ListTradingBooksUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyBookListUseCase
import com.refinvest.core.tradingreview.adapter.web.ownerquery.BookListWebProxy
import jakarta.servlet.http.HttpServletRequest
import org.springframework.util.NumberUtils
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/trading-accounts/{tradingAccountId}/books")
class TradingAccountBookController(
    private val createBook: CreateTradingBookUseCase,
    private val listBooks: ListTradingBooksUseCase,
    private val bookListProxy: ProxyBookListUseCase? = null,
    private val bookCreateProxy: ProxyBookCreateUseCase? = null,
) {
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun createBook(
        @PathVariable tradingAccountId: Long,
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        @Valid @RequestBody request: CreateTradingBookRequest,
        servletRequest: HttpServletRequest,
    ): Any {
        bookCreateProxy?.let { return BookCreateWebProxy.respond(it, tradingAccountId, request, servletRequest) }

        return TradingBookResponse.from(createBook.execute(CreateTradingBookCommand(
            TradingAccountId(tradingAccountId), request.displayName, request.productFamily, request.positionMode,
            request.settlementAsset, request.reviewTimezone, requireNotNull(key),
        )))
    }

    @GetMapping
    fun listBooks(@PathVariable tradingAccountId: String, request: HttpServletRequest): Any {
        bookListProxy?.let { return BookListWebProxy.respond(it, request) }

        // Preserve the legacy conversion only when this capability is not selected.
        fun legacyNumber(name: String, default: Int): Int {
            val value = request.getParameter(name)?.takeIf { it.isNotEmpty() } ?: return default
            return NumberUtils.parseNumber(value, Int::class.javaObjectType).toInt()
        }
        val parent = NumberUtils.parseNumber(tradingAccountId, Long::class.javaObjectType).toLong()
        return listBooks(parent, legacyNumber("page", 0), legacyNumber("size", 20))
    }

    fun listBooks(tradingAccountId: Long, page: Int, size: Int): TradingPageResponse<TradingBookResponse> {
        val result = listBooks.execute(ListTradingBooksQuery(TradingAccountId(tradingAccountId), page, size))
        return TradingPageResponse(result.items.map(TradingBookResponse::from), result.page, result.size, result.total)
    }
}
