package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.analysis-runs-list-proxy", name = ["enabled"], havingValue = "true")
class AnalysisRunsListProxyController(private val proxy: ProxyAnalysisUseCase) {
    @GetMapping("/trading-books/{tradingBookId}/analysis-runs")
    fun list(request: HttpServletRequest): Any =
        proxy.relay(request, AnalysisProxyRoute.RUNS_LIST) { (book) ->
            val bookId = requireNotNull(book.toLongOrNull())
            require(book == bookId.toString())
            val input = AnalysisReadInput.page(request)
            AnalysisRequest.RunsList(bookId, input.page, input.size)
        }
}
