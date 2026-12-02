package com.refinvest.core.tradingreview.adapter.web.importsession

import com.refinvest.core.tradingreview.adapter.web.pagination.TradingPageResponse
import com.refinvest.core.tradingreview.domain.valueobject.TradingBookId
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ListTradingImportsQuery
import com.refinvest.core.tradingreview.port.inbound.importsession.list.ListTradingImportsUseCase
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.ObjectMapper
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty

@RestController
@RequestMapping("/trading-books/{tradingBookId}/imports")
@ConditionalOnProperty(prefix = "trading-review.import-session-list-proxy", name = ["enabled"], havingValue = "false", matchIfMissing = true)
class TradingBookImportController(
    private val listImports: ListTradingImportsUseCase,
    private val mapper: ObjectMapper,
) {
    @GetMapping
    fun list(@PathVariable tradingBookId: Long, @RequestParam(defaultValue = "0") page: Int,
             @RequestParam(defaultValue = "20") size: Int): TradingPageResponse<TradingImportSessionResponse> {
        val result = listImports.execute(ListTradingImportsQuery(TradingBookId(tradingBookId), page, size))
        return TradingPageResponse(result.items.map { TradingImportSessionResponse.from(it, mapper) },
            result.page, result.size, result.total)
    }
}
