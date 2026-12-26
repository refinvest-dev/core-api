package com.refinvest.core.tradingreview.port.inbound.analysis.relay

import com.refinvest.core.tradingreview.port.common.analysis.AnalysisRequest

class AnalysisProxyCommand(val request: AnalysisRequest, val traceParent: String?, val traceState: String?)
