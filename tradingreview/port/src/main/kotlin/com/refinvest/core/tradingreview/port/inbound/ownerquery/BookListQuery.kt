package com.refinvest.core.tradingreview.port.inbound.ownerquery

data class BookListQuery(val accountId: Long, val page: Int, val size: Int, val traceParent: String?, val traceState: String?)
