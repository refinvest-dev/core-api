package com.refinvest.core.tradingreview.port.inbound.importsession.list

data class ImportSessionListProxyQuery(
    val bookId: Long, val page: Int, val size: Int, val traceParent: String?, val traceState: String?,
)
