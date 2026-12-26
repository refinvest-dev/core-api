package com.refinvest.core.tradingreview.port.outbound.analysis.relay

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall
import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest
import com.refinvest.core.tradingreview.port.outbound.ownerquery.OwnerQueryDelegation
import java.time.Duration

fun interface AnalysisGateway {
    fun relay(
        request: AnalysisRequest, traceParent: String?, traceState: String?, delegation: OwnerQueryDelegation, budget: Duration,
    ): AnalysisRelayCall
}
