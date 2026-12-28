package com.refinvest.core.tradingreview.port.inbound.ledgerrevision.list

import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall

fun interface ProxyLedgerRevisionListUseCase {
    fun execute(query: LedgerRevisionListProxyQuery): StagedRelayCall
}
