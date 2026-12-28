package com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get

data class LedgerRevisionGetProxyQuery(val ledgerRevisionId: String, val traceParent: String?, val traceState: String?)
