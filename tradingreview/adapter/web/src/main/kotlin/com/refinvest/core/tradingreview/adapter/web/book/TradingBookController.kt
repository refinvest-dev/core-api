package com.refinvest.core.tradingreview.adapter.web.book

import com.refinvest.core.tradingreview.adapter.web.deletion.SubtreeDeleteWebProxy
import com.refinvest.core.tradingreview.adapter.web.deletion.TradingDeletionResponse
import com.refinvest.core.tradingreview.domain.valueobject.TradingBookId
import com.refinvest.core.tradingreview.port.inbound.book.delete.BookDeleteProxyCommand
import com.refinvest.core.tradingreview.port.inbound.book.delete.DeleteTradingBookCommand
import com.refinvest.core.tradingreview.port.inbound.book.delete.DeleteTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.book.delete.ProxyBookDeleteUseCase
import com.refinvest.core.tradingreview.port.inbound.book.get.GetTradingBookQuery
import com.refinvest.core.tradingreview.port.inbound.book.get.GetTradingBookUseCase
import com.refinvest.core.tradingreview.port.inbound.ownerquery.ProxyOwnerMetadataUseCase
import com.refinvest.core.tradingreview.port.common.ownerquery.OwnerMetadataResource
import com.refinvest.core.tradingreview.adapter.web.ownerquery.OwnerMetadataWebProxy
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.util.NumberUtils
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/trading-books")
class TradingBookController(
    private val getBook: GetTradingBookUseCase,
    private val deleteBook: DeleteTradingBookUseCase,
    private val ownerQueryProxy: ProxyOwnerMetadataUseCase? = null,
    private val bookDeleteProxy: ProxyBookDeleteUseCase? = null,
) {
    @GetMapping("/{tradingBookId}")
    // Transitional adapter boundary: retain the synchronous legacy DTO unless the explicit proxy is prepared.
    fun get(@PathVariable tradingBookId: Long, request: HttpServletRequest): Any =
        ownerQueryProxy?.let { OwnerMetadataWebProxy.respond(it, OwnerMetadataResource.BOOK, tradingBookId, request) }
            ?: TradingBookResponse.from(getBook.execute(GetTradingBookQuery(TradingBookId(tradingBookId))))

    @DeleteMapping("/{tradingBookId}")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun delete(
        @PathVariable tradingBookId: String,
        @RequestHeader("Idempotency-Key", required = false) key: String?,
        request: HttpServletRequest,
    ): Any {
        bookDeleteProxy?.let { proxy ->
            return SubtreeDeleteWebProxy.respond(tradingBookId, "/trading-books", request) { id, keyValue, parent, state ->
                proxy.execute(BookDeleteProxyCommand(id, keyValue, parent, state))
            }
        }

        val id = NumberUtils.parseNumber(tradingBookId, Long::class.javaObjectType)
        return TradingDeletionResponse.from(deleteBook.execute(DeleteTradingBookCommand(TradingBookId(id), requireNotNull(key))))
    }
}
