package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.analysis-review-units-list-proxy", name = ["enabled"], havingValue = "true")
class AnalysisReviewUnitsListProxyController(private val proxy: ProxyAnalysisUseCase) {
    @GetMapping("/trading-analysis-runs/{analysisRunId}/review-units")
    fun list(request: HttpServletRequest): Any =
        proxy.relay(request, AnalysisProxyRoute.REVIEW_UNITS_LIST) { (run) ->
            val input = AnalysisReadInput.page(request, "metricId", "membershipRole")
            AnalysisRequest.ReviewUnitsList(run, input.page, input.size, input.filters["metricId"], input.filters["membershipRole"])
        }
}
