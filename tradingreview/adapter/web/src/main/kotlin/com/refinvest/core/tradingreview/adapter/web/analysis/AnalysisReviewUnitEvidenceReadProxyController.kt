package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.analysis-review-unit-evidence-read-proxy", name = ["enabled"], havingValue = "true")
class AnalysisReviewUnitEvidenceReadProxyController(private val proxy: ProxyAnalysisUseCase) {
    @GetMapping("/trading-analysis-runs/{analysisRunId}/review-units/{reviewUnitId}/evidence")
    fun get(request: HttpServletRequest): Any =
        proxy.relay(request, AnalysisProxyRoute.REVIEW_UNIT_EVIDENCE_READ) { (run, unit) ->
            val input = AnalysisReadInput.page(request)
            AnalysisRequest.ReviewUnitEvidenceRead(run, AnalysisReadInput.unitId(unit), input.page, input.size)
        }
}
