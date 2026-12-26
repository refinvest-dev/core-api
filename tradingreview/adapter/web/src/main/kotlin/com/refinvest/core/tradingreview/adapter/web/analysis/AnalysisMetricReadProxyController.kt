package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.analysis-metric-read-proxy", name = ["enabled"], havingValue = "true")
class AnalysisMetricReadProxyController(private val proxy: ProxyAnalysisUseCase) {
    @GetMapping("/trading-analysis-runs/{analysisRunId}/metrics/{metricId}")
    fun get(request: HttpServletRequest): Any =
        proxy.relay(request, AnalysisProxyRoute.METRIC_READ) { (run, metric) ->
            AnalysisReadInput.requireNone(request)
            AnalysisRequest.MetricRead(run, metric)
        }
}
