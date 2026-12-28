package com.refinvest.core.tradingreview.port.inbound.ledgerrevision.get

import com.refinvest.core.tradingreview.port.common.ledgerrevision.LedgerRevisionRelayCall

fun interface ProxyLedgerRevisionGetUseCase {
    fun execute(query: LedgerRevisionGetProxyQuery): LedgerRevisionRelayCall
}
