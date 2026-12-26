package com.refinvest.core.tradingreview.adapter.web.analysis

import com.refinvest.core.tradingreview.port.inbound.analysis.relay.ProxyAnalysisUseCase
import jakarta.servlet.http.HttpServletRequest
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@ConditionalOnProperty(prefix = "trading-review.analysis-admit-proxy", name = ["enabled"], havingValue = "true")
class AnalysisAdmitProxyController(private val proxy: ProxyAnalysisUseCase) {
    @PostMapping("/ledger-revisions/{ledgerRevisionId}/analyses")
    fun admit(request: HttpServletRequest): Any =
        proxy.relay(request, AnalysisProxyRoute.ADMIT) { (revision) -> AnalysisAdmissionInput.read(request, revision) }
}
