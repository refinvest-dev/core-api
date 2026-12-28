package com.refinvest.core.tradingreview.port.inbound.importsession.list

import com.refinvest.core.tradingreview.port.common.ownerquery.StagedRelayCall

fun interface ProxyImportSessionListUseCase {
    fun execute(query: ImportSessionListProxyQuery): StagedRelayCall
}
