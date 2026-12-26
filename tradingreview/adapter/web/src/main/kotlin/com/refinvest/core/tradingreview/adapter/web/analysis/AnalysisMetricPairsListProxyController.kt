package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.analysis-metric-pairs-list-proxy", name = ["enabled"], havingValue = "true")
class AnalysisMetricPairsListProxyController(private val proxy: ProxyAnalysisUseCase) {
    @GetMapping("/trading-analysis-runs/{analysisRunId}/metrics/{metricId}/pairs")
    fun list(request: HttpServletRequest): Any =
        proxy.relay(request, AnalysisProxyRoute.METRIC_PAIRS_LIST) { (run, metric) ->
            val input = AnalysisReadInput.page(request)
            AnalysisRequest.MetricPairsList(run, metric, input.page, input.size)
        }
}
