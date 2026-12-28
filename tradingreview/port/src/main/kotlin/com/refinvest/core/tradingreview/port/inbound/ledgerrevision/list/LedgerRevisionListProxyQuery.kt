package com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list

data class LedgerRevisionListProxyQuery(
    val bookId: Long, val page: Int, val size: Int, val traceParent: String?, val traceState: String?,
)
