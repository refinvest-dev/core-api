package com.refinvest.core.tradingreview.port.inbound.analysis.relay

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRelayCall

fun interface ProxyAnalysisUseCase {
    fun execute(command: AnalysisProxyCommand): AnalysisRelayCall
}
