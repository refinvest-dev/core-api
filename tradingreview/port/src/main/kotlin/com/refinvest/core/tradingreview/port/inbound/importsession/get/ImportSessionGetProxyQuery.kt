package com.refinvest.core.tradingreview.port.inbound.importsession.get

data class ImportSessionGetProxyQuery(val sessionId: Long, val traceParent: String?, val traceState: String?) {
    override fun toString() = "ImportSessionGetProxyQuery(redacted)"
}
