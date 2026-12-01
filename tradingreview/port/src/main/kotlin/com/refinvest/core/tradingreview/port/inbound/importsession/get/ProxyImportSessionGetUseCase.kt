package com.refinvest.core.tradingreview.port.inbound.importsession.get

import com.refinvest.core.tradingreview.port.common.importsession.ImportSessionRelayCall

fun interface ProxyImportSessionGetUseCase {
    fun execute(query: ImportSessionGetProxyQuery): ImportSessionRelayCall
}
