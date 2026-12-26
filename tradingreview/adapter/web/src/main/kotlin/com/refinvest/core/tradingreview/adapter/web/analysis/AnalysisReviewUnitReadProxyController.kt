package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.adapter.web.ownerquery.AccountListQueryParser
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.analysis-review-unit-read-proxy", name = ["enabled"], havingValue = "true")
class AnalysisReviewUnitReadProxyController(private val proxy: ProxyAnalysisUseCase) {
    @GetMapping("/trading-analysis-runs/{analysisRunId}/review-units/{reviewUnitId}")
    fun get(request: HttpServletRequest): Any =
        proxy.relay(request, AnalysisProxyRoute.REVIEW_UNIT_READ) { (run, unit) ->
            AnalysisReadInput.requireNone(request)
            // The unit ID is an opaque text, so unlike the other IDs it may be escaped. A plus sign in a path is itself.
            AnalysisRequest.ReviewUnitRead(run, AccountListQueryParser.decode(unit.replace("+", "%2B")))
        }
}
